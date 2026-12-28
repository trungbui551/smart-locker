import { useCallback, useEffect, useState } from 'react';
import {
  Activity,
  AlertCircle,
  Box,
  CheckCircle2,
  ClipboardList,
  FileText,
  Grid2x2,
  History,
  KeyRound,
  LogIn,
  LogOut,
  Mail,
  Package,
  PackagePlus,
  Radio,
  Settings,
  ShieldCheck,
  User,
  UserPlus,
  Users,
} from 'lucide-react';
import {
  adminApi,
  authApi,
  clearSession,
  deliveryApi,
  getSavedToken,
  getSavedUser,
  lockerApi,
  operatorApi,
  saveSession,
  setUnauthorizedHandler,
} from './api/client';
import { ROLE_LABELS } from './data/mockData';
import { DESIGN_THEMES } from './data/themes';
import { IS_DESKTOP_APP, IS_MOBILE_APP } from './config';
import ScreenAuthBundle from './components/ScreenAuthBundle';
import ScreenS5RecipientOrders from './components/ScreenS5RecipientOrders';
import ScreenS6OtpPickup from './components/ScreenS6OtpPickup';
import ScreenS7ShipperDropoff from './components/ScreenS7ShipperDropoff';
import ScreenS8ConfirmDropoff from './components/ScreenS8ConfirmDropoff';
import ScreenS9ShipperHistory from './components/ScreenS9ShipperHistory';
import ScreenS10SystemStatus from './components/ScreenS10SystemStatus';
import ScreenS11LockerMap from './components/ScreenS11LockerMap';
import ScreenS12OperatorOrders from './components/ScreenS12OperatorOrders';
import ScreenS13AuditLog from './components/ScreenS13AuditLog';
import ScreenS14AdminUsers from './components/ScreenS14AdminUsers';
import ScreenS15AdminLockers from './components/ScreenS15AdminLockers';

// Các màn hình dữ liệu thay đổi liên tục: tự tải lại ngầm mỗi 5 giây (S10 có bộ đếm riêng)
const AUTO_REFRESH_MS = 5000;

// Nhóm màn hình theo đúng 5 nhóm trong docs/design-spec.md (đủ 15 màn hình S1–S15 nối API thật)
const ALL_ROLE_GROUPS = [
  {
    key: 'AUTH',
    label: 'Tài khoản (S1–S4)',
    defaultScreen: 'S1',
    screens: [
      { id: 'S1', shortLabel: 'S1 · Đ.nhập', label: 'S1 · Đăng nhập', title: 'Đăng nhập hệ thống', Icon: LogIn },
      { id: 'S2', shortLabel: 'S2 · Đ.ký', label: 'S2 · Đăng ký', title: 'Đăng ký tài khoản mới', Icon: UserPlus },
      { id: 'S3', shortLabel: 'S3 · Quên MK', label: 'S3 · Quên mật khẩu', title: 'Quên mật khẩu qua Email', Icon: Mail },
      { id: 'S4', shortLabel: 'S4 · Hồ sơ', label: 'S4 · Hồ sơ & Server', title: 'Hồ sơ cá nhân & Máy chủ', Icon: User },
    ],
  },
  {
    key: 'RECIPIENT',
    label: 'Người nhận (S5–S6)',
    defaultScreen: 'S5',
    screens: [
      { id: 'S5', shortLabel: 'S5 · Đơn', label: 'S5 · Đơn của tôi', title: 'Danh sách đơn hàng của tôi', Icon: Package },
      { id: 'S6', shortLabel: 'S6 · OTP', label: 'S6 · Mở bằng OTP', title: 'Chi tiết đơn & Mở ngăn bằng OTP', Icon: KeyRound },
    ],
  },
  {
    key: 'COURIER',
    label: 'Shipper (S7–S9)',
    defaultScreen: 'S7',
    screens: [
      { id: 'S7', shortLabel: 'S7 · Gửi', label: 'S7 · Chọn tủ & Gửi', title: 'Chọn tủ & Tạo đơn gửi hàng theo cỡ', Icon: PackagePlus },
      { id: 'S8', shortLabel: 'S8 · Cửa', label: 'S8 · Xác nhận cửa', title: 'Xác nhận mở cửa & Bỏ hàng vào ngăn', Icon: CheckCircle2 },
      { id: 'S9', shortLabel: 'S9 · Lịch sử', label: 'S9 · Lịch sử gửi', title: 'Lịch sử đơn hàng đã gửi', Icon: History },
    ],
  },
  {
    key: 'OPERATOR',
    label: 'Vận hành (S10–S13)',
    defaultScreen: 'S10',
    screens: [
      { id: 'S10', shortLabel: 'Hệ thống', label: 'Hệ thống', title: 'Quản lý trạng thái hệ thống', Icon: Activity },
      { id: 'S11', shortLabel: 'Sơ đồ tủ', label: 'Sơ đồ tủ', title: 'Danh sách tủ & Sơ đồ ngăn trực quan', Icon: Grid2x2 },
      { id: 'S12', shortLabel: 'Đơn & Sự cố', label: 'Đơn & Sự cố', title: 'Quản lý đơn hàng & Hỗ trợ sự cố', Icon: ClipboardList },
      { id: 'S13', shortLabel: 'Nhật ký', label: 'Nhật ký', title: 'Nhật ký thao tác (Audit Log)', Icon: FileText },
    ],
  },
  {
    key: 'ADMIN',
    label: 'Admin (S14–S15)',
    defaultScreen: 'S14',
    screens: [
      { id: 'S14', shortLabel: 'Tài khoản', label: 'Tài khoản', title: 'Quản lý tài khoản người dùng', Icon: Users },
      { id: 'S15', shortLabel: 'Cấu hình tủ', label: 'Cấu hình tủ', title: 'Quản lý cấu hình Tủ & Ngăn', Icon: Settings },
    ],
  },
];

// Lọc nhóm màn hình theo nền tảng: Mobile Android chỉ hiện S1–S9; Desktop Electron chỉ hiện S1–S4 & S10–S15
const ROLE_GROUPS = IS_MOBILE_APP
  ? ALL_ROLE_GROUPS.filter((g) => ['AUTH', 'RECIPIENT', 'COURIER'].includes(g.key))
  : IS_DESKTOP_APP
  ? ALL_ROLE_GROUPS.filter((g) => ['AUTH', 'OPERATOR', 'ADMIN'].includes(g.key)).map((g) =>
      // Tự đăng ký chỉ tạo tài khoản Người nhận, mà tài khoản này không dùng được bản Desktop
      g.key === 'AUTH' ? { ...g, label: 'Tài khoản', screens: g.screens.filter((s) => s.id !== 'S2') } : g
    )
  : ALL_ROLE_GROUPS;

function findGroupByScreen(screenId) {
  return ROLE_GROUPS.find((g) => g.screens.some((s) => s.id === screenId)) || ROLE_GROUPS[0];
}

function getDefaultScreenForRole(role) {
  if (IS_MOBILE_APP) {
    if (role === 'RECIPIENT') return 'S5';
    if (role === 'COURIER') return 'S7';
    return 'S4';
  }
  if (IS_DESKTOP_APP) {
    if (role === 'OPERATOR') return 'S10';
    if (role === 'ADMIN') return 'S14';
    return 'S4';
  }
  if (role === 'RECIPIENT') return 'S5';
  if (role === 'COURIER') return 'S7';
  if (role === 'OPERATOR') return 'S10';
  if (role === 'ADMIN') return 'S14';
  return 'S1';
}

function getAllowedNavScreens(role) {
  const byId = Object.fromEntries(ALL_ROLE_GROUPS.flatMap((g) => g.screens).map((s) => [s.id, s]));
  if (!role) {
    return IS_DESKTOP_APP ? [byId.S1, byId.S3, byId.S4] : [byId.S1, byId.S2, byId.S3, byId.S4];
  }
  if (role === 'RECIPIENT') return [byId.S5, byId.S6, byId.S4];
  if (role === 'COURIER') return [byId.S7, byId.S8, byId.S9, byId.S4];
  if (role === 'OPERATOR') return [byId.S10, byId.S11, byId.S12, byId.S13];
  if (role === 'ADMIN') {
    return IS_MOBILE_APP
      ? [byId.S4]
      : [byId.S10, byId.S11, byId.S12, byId.S13, byId.S14, byId.S15];
  }
  return [byId.S1, byId.S4];
}

export default function App() {
  const theme = DESIGN_THEMES.navyWarm3d;

  // === DỮ LIỆU THẬT 100% TỪ BACKEND (đủ 15 màn hình S1–S15) ===
  const [currentUser, setCurrentUser] = useState(() => (getSavedToken() ? getSavedUser() : null));
  const [activeScreen, setActiveScreen] = useState(() => {
    const saved = getSavedToken() ? getSavedUser() : null;
    return saved ? getDefaultScreenForRole(saved.role) : 'S1';
  });
  const [sessionNotice, setSessionNotice] = useState('');
  const [apiError, setApiError] = useState('');

  const [lockers, setLockers] = useState([]);
  const [lockersLoading, setLockersLoading] = useState(false);

  const [deliveries, setDeliveries] = useState([]);
  const [deliveriesLoading, setDeliveriesLoading] = useState(false);
  const [selectedDeliveryId, setSelectedDeliveryId] = useState(null);
  const [pendingDelivery, setPendingDelivery] = useState(null);

  const [systemStatus, setSystemStatus] = useState(null);
  const [systemLoading, setSystemLoading] = useState(false);

  const [auditLogs, setAuditLogs] = useState([]);
  const [auditLoading, setAuditLoading] = useState(false);

  const [adminUsers, setAdminUsers] = useState([]);
  const [usersLoading, setUsersLoading] = useState(false);

  const [selectedLockerForMap, setSelectedLockerForMap] = useState('L01');

  const activeGroup = findGroupByScreen(activeScreen);
  const activeScreenMeta = activeGroup.screens.find((s) => s.id === activeScreen);
  const navScreens = getAllowedNavScreens(currentUser?.role);

  // Kết quả trả về muộn của tài khoản cũ phải bị bỏ qua sau khi đã đổi tài khoản
  const isStale = (token) => token !== getSavedToken();

  const clearData = useCallback(() => {
    setDeliveries([]);
    setLockers([]);
    setSystemStatus(null);
    setAuditLogs([]);
    setAdminUsers([]);
    setPendingDelivery(null);
    setSelectedDeliveryId(null);
    setApiError('');
  }, []);

  const loadLockers = useCallback(async (silent = false) => {
    const token = getSavedToken();
    if (!token) return;
    if (!silent) setLockersLoading(true);
    try {
      const data = await lockerApi.list();
      if (isStale(token)) return;
      setLockers(Array.isArray(data) ? data : []);
      setApiError('');
    } catch (err) {
      if (!silent) setApiError(err.message);
    } finally {
      if (!silent) setLockersLoading(false);
    }
  }, []);

  const loadDeliveries = useCallback(async (silent = false) => {
    const token = getSavedToken();
    if (!token) return;
    if (!silent) setDeliveriesLoading(true);
    try {
      const data = await deliveryApi.myList();
      if (isStale(token)) return;
      const list = Array.isArray(data) ? data : [];
      setDeliveries(list);
      setSelectedDeliveryId((prev) => {
        // Làm mới ngầm: giữ nguyên đơn đang xem. Vừa vào màn hình: ưu tiên đơn đang chờ nhận
        const current = list.find((d) => d.id === prev);
        if (current && (silent || current.status === 'READY')) return prev;
        return (list.find((d) => d.status === 'READY') || current || list[0])?.id || null;
      });
      setApiError('');
    } catch (err) {
      if (!silent) setApiError(err.message);
    } finally {
      if (!silent) setDeliveriesLoading(false);
    }
  }, []);

  const loadSystemDashboard = useCallback(
    async (silent = false) => {
      const token = getSavedToken();
      if (!token) return;
      if (!silent) setSystemLoading(true);
      try {
        const [statusData, lockerData, deliveryData] = await Promise.all([
          operatorApi.systemStatus(),
          lockerApi.list(),
          deliveryApi.myList(),
        ]);
        if (isStale(token)) return;
        setSystemStatus(statusData);
        setLockers(Array.isArray(lockerData) ? lockerData : []);
        setDeliveries(Array.isArray(deliveryData) ? deliveryData : []);
        setApiError('');
      } catch (err) {
        if (isStale(token)) return;
        // Không giữ số liệu cũ: màn hình trạng thái phải báo ngay khi mất kết nối Backend
        setSystemStatus(null);
        setApiError(err.message);
      } finally {
        if (!silent) setSystemLoading(false);
      }
    },
    []
  );

  const loadAuditLogs = useCallback(async () => {
    if (!getSavedToken()) return;
    setAuditLoading(true);
    try {
      const data = await operatorApi.auditLogs();
      setAuditLogs(Array.isArray(data) ? data : []);
      setApiError('');
    } catch (err) {
      setApiError(err.message);
    } finally {
      setAuditLoading(false);
    }
  }, []);

  const loadAdminUsers = useCallback(async () => {
    if (!getSavedToken()) return;
    setUsersLoading(true);
    try {
      const data = await adminApi.listUsers();
      setAdminUsers(Array.isArray(data) ? data : []);
      setApiError('');
    } catch (err) {
      setApiError(err.message);
    } finally {
      setUsersLoading(false);
    }
  }, []);

  // Xử lý tự động khi JWT hết hạn (401)
  useEffect(() => {
    setUnauthorizedHandler((msg) => {
      setCurrentUser(null);
      clearData();
      setSessionNotice(msg || 'Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.');
      setActiveScreen('S1');
    });
    return () => setUnauthorizedHandler(null);
  }, [clearData]);

  // Kiểm tra phiên lưu sẵn khi tải lại trang
  useEffect(() => {
    if (!getSavedToken()) return;
    authApi
      .me()
      .then((user) => {
        setCurrentUser(user);
        saveSession(getSavedToken(), user);
      })
      .catch(() => {
        // 401 đã được unauthorizedHandler xử lý
      });
  }, []);

  // Tự tải dữ liệu thật mỗi khi đổi màn hình
  useEffect(() => {
    if (!currentUser) return undefined;
    const role = currentUser.role;

    if (['S5', 'S6'].includes(activeScreen) && role === 'RECIPIENT') {
      loadDeliveries();
    } else if (activeScreen === 'S7' && role === 'COURIER') {
      loadLockers();
    } else if (activeScreen === 'S9' && role === 'COURIER') {
      loadDeliveries();
    } else if (activeScreen === 'S10' && (role === 'OPERATOR' || role === 'ADMIN')) {
      loadSystemDashboard();
    } else if (activeScreen === 'S11' && (role === 'OPERATOR' || role === 'ADMIN')) {
      loadLockers();
      loadDeliveries(true);
    } else if (activeScreen === 'S12' && (role === 'OPERATOR' || role === 'ADMIN')) {
      loadDeliveries();
    } else if (activeScreen === 'S13' && (role === 'OPERATOR' || role === 'ADMIN')) {
      loadAuditLogs();
    } else if (activeScreen === 'S14' && role === 'ADMIN') {
      loadAdminUsers();
    } else if (activeScreen === 'S15' && role === 'ADMIN') {
      loadLockers();
    }

    // Tự làm mới ngầm (không hiện vòng xoay, bỏ qua khi người dùng đang ở tab khác)
    const refreshers = {
      S5: [loadDeliveries],
      S6: [loadDeliveries],
      S7: [loadLockers],
      S9: [loadDeliveries],
      S11: [loadLockers, loadDeliveries],
      S12: [loadDeliveries],
      S15: [loadLockers],
    }[activeScreen];
    if (!refreshers) return undefined;
    const timer = setInterval(() => {
      if (!document.hidden) refreshers.forEach((load) => load(true));
    }, AUTO_REFRESH_MS);
    return () => clearInterval(timer);
  }, [
    activeScreen,
    currentUser,
    loadAdminUsers,
    loadAuditLogs,
    loadDeliveries,
    loadLockers,
    loadSystemDashboard,
  ]);

  const handleAuthSuccess = (token, user) => {
    saveSession(token, user);
    clearData();
    setCurrentUser(user);
    setSessionNotice('');
    setActiveScreen(getDefaultScreenForRole(user.role));
  };

  const handleLogout = () => {
    clearSession();
    setCurrentUser(null);
    clearData();
    setSessionNotice('Bạn đã đăng xuất thành công.');
    setActiveScreen('S1');
  };

  // Hàm cố định (useCallback) để các màn hình con không phải đặt lại bộ đếm mỗi lần App vẽ lại
  const refreshDeliveriesSilently = useCallback(() => loadDeliveries(true), [loadDeliveries]);

  // Kiểm tra phân quyền hiển thị rõ ràng trước khi gọi API
  const isProtectedScreen = !['S1', 'S2', 'S3', 'S4'].includes(activeScreen);
  const isRecipientScreen = ['S5', 'S6'].includes(activeScreen);
  const isCourierScreen = ['S7', 'S8', 'S9'].includes(activeScreen);
  const isOperatorScreen = ['S10', 'S11', 'S12', 'S13'].includes(activeScreen);
  const isAdminScreen = ['S14', 'S15'].includes(activeScreen);

  const roleMismatchMsg = (() => {
    if (!currentUser || !isProtectedScreen) return '';
    if (isRecipientScreen && currentUser.role !== 'RECIPIENT') {
      return 'Màn hình này dành cho Người nhận (RECIPIENT). Hãy đổi sang tài khoản recipient tại S1.';
    }
    if (isCourierScreen && currentUser.role !== 'COURIER') {
      return 'Màn hình này dành cho Shipper (COURIER). Hãy đổi sang tài khoản courier tại S1.';
    }
    if (isOperatorScreen && currentUser.role !== 'OPERATOR' && currentUser.role !== 'ADMIN') {
      return 'Màn hình này dành cho Nhân viên vận hành (OPERATOR) hoặc Admin. Hãy đổi tài khoản tại S1.';
    }
    if (isAdminScreen && currentUser.role !== 'ADMIN') {
      return 'Màn hình này chỉ dành cho Quản trị viên (ADMIN). Hãy đổi sang tài khoản admin tại S1.';
    }
    return '';
  })();

  const isAuthShowcase = !IS_MOBILE_APP && ['S1', 'S2', 'S3'].includes(activeScreen);

  return (
    <div className={`min-h-screen flex flex-col transition-colors duration-200 pb-16 lg:pb-0 ${theme.pageBg}`}>
      {/* Khung ứng dụng chính có @container */}
      <div className="@container flex-1 flex flex-col mx-auto w-full">
        {/* Header Website Navy Đậm — gọn 1 dòng, không tràn thanh cuộn */}
        <header className={`sticky top-0 z-30 shrink-0 backdrop-blur ${theme.headerBg}`}>
          <div className="max-w-7xl mx-auto px-4 lg:px-6 h-16 flex items-center justify-between gap-3">
            <button
              type="button"
              onClick={() => setActiveScreen(currentUser ? getDefaultScreenForRole(currentUser.role) : 'S1')}
              className="tap-spring flex items-center gap-2.5 min-w-0 text-left cursor-pointer shrink-0"
            >
              <img
                src="/logo.png"
                alt="Logo Smart Locker"
                className="w-9 h-9 object-contain shrink-0 drop-shadow-sm"
              />
              <div className="min-w-0">
                <div className={`font-extrabold text-base leading-tight truncate ${theme.headerHeading}`}>Smart Locker</div>
                <div className={`text-[11px] truncate hidden sm:block ${theme.headerMuted}`}>Cổng dịch vụ tủ khóa thông minh</div>
              </div>
            </button>

            {/* Thanh menu ngang Website (hiển thị từ lg: 1024px trở lên, đủ chỗ cho cả 6 mục Admin không tràn) */}
            <nav className="hidden lg:flex items-center gap-1" aria-label="Điều hướng màn hình">
              {navScreens.map(({ id, label, Icon }) => {
                const isActive = activeScreen === id;
                const cleanLabel = label.replace(/^S\d+\s*·\s*/, '');
                return (
                  <button
                    key={id}
                    type="button"
                    onClick={() => setActiveScreen(id)}
                    className={`min-h-[38px] px-2.5 xl:px-3 py-1.5 text-xs font-semibold inline-flex items-center gap-1.5 cursor-pointer shrink-0 ${
                      isActive ? theme.navActive : theme.navIdle
                    }`}
                  >
                    <Icon className="w-3.5 h-3.5 shrink-0" aria-hidden="true" />
                    <span className="whitespace-nowrap">{cleanLabel}</span>
                  </button>
                );
              })}
            </nav>

            {/* Khu vực tài khoản bên phải header */}
            <div className="flex items-center gap-2 shrink-0">
              <button
                type="button"
                onClick={() => setActiveScreen(currentUser ? 'S4' : 'S1')}
                className={`tap-spring inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs font-semibold cursor-pointer ${theme.headerPill}`}
              >
                <Box className="w-3.5 h-3.5" aria-hidden="true" />
                <span className="max-w-[110px] truncate">
                  {currentUser ? ROLE_LABELS[currentUser.role] || currentUser.role : 'Đăng nhập'}
                </span>
              </button>

              {currentUser && (
                <button
                  type="button"
                  onClick={handleLogout}
                  title="Đăng xuất"
                  className="tap-spring hidden lg:inline-flex items-center gap-1 px-2.5 py-1.5 rounded-full text-xs font-semibold bg-white/10 hover:bg-rose-600 text-blue-100 hover:text-white transition-colors cursor-pointer"
                >
                  <LogOut className="w-3.5 h-3.5" aria-hidden="true" />
                  <span>Thoát</span>
                </button>
              )}
            </div>
          </div>
        </header>

        {/* Thanh Breadcrumb & Trạng thái trang (chỉ hiện trên màn hình rộng >= 1024px để không bị xuống dòng chật chội) */}
        {!IS_MOBILE_APP && !isAuthShowcase && (
          <div className="hidden lg:block bg-[#FFFDF9] border-b border-[#E2D9CC]">
            <div className="max-w-7xl mx-auto px-6 py-2.5 flex items-center justify-between gap-4 text-xs">
              <div className="flex items-center gap-2 text-[#475569] whitespace-nowrap">
                <span className="font-semibold text-[#172554]">Smart Locker</span>
                <span>/</span>
                <span className="font-semibold text-[#EA580C]">
                  {activeGroup.label.replace(/\s*\(S\d+[–-]S\d+\)/, '')}
                </span>
                <span>/</span>
                <span className="text-[#1E293B] font-medium">{activeScreenMeta?.title}</span>
              </div>
              <div className="flex items-center gap-3 text-[#475569] whitespace-nowrap">
                <span className="inline-flex items-center gap-1.5">
                  <span className="w-2 h-2 rounded-full bg-emerald-500" />
                  <span>Hệ thống sẵn sàng</span>
                </span>
                {currentUser && (
                  <span>
                    Tài khoản: <strong className="text-[#172554]">{currentUser.fullName}</strong> ({currentUser.username})
                  </span>
                )}
              </div>
            </div>
          </div>
        )}

        {/* Nội dung chính với hiệu ứng chuyển cảnh vật lý lò xo */}
        <main className="flex-1 max-w-7xl w-full mx-auto px-4 @2xl:px-6 py-6">
          <div key={activeScreen} className="space-y-6 animate-screen-enter">
          {!isAuthShowcase && (
            <div className="flex flex-col @2xl:flex-row @2xl:items-end justify-between gap-2">
              <div>
                <span className={`text-xs font-bold uppercase tracking-wider @2xl:hidden ${theme.accentText}`}>
                  {activeGroup.label.replace(/\s*\(S\d+[–-]S\d+\)/, '')}
                </span>
                <h1 className={`text-xl @2xl:text-2xl font-extrabold tracking-tight mt-0.5 ${theme.heading}`}>
                  {activeScreenMeta?.title}
                </h1>
              </div>
            </div>
          )}

          {apiError && isProtectedScreen && !roleMismatchMsg && (
            <div className="rounded-xl p-3 bg-rose-50 border border-rose-200 text-rose-800 text-xs font-medium flex items-center justify-between gap-2">
              <span className="inline-flex items-center gap-2">
                <AlertCircle className="w-4 h-4 shrink-0" />
                {apiError}
              </span>
              <button
                type="button"
                onClick={() => setApiError('')}
                className="underline font-bold cursor-pointer shrink-0"
              >
                Ẩn
              </button>
            </div>
          )}

          {/* Chưa đăng nhập mà vào màn hình cần xác thực */}
          {isProtectedScreen && !currentUser && (
            <div className={`${theme.card} p-8 text-center space-y-3`}>
              <h2 className={`text-base font-bold ${theme.heading}`}>Bạn cần đăng nhập để dùng chức năng này</h2>
              <p className={`text-xs ${theme.mutedText}`}>
                Mỗi nhóm màn hình dành cho một vai trò. Hãy đăng nhập bằng tài khoản phù hợp.
              </p>
              <button
                type="button"
                onClick={() => setActiveScreen('S1')}
                className={`min-h-[44px] px-5 py-2.5 text-sm font-bold cursor-pointer ${theme.primaryBtn}`}
              >
                Đi tới trang Đăng nhập (S1)
              </button>
            </div>
          )}

          {/* Sai vai trò */}
          {roleMismatchMsg && (
            <div className={`${theme.card} p-6 text-center space-y-3`}>
              <h2 className={`text-base font-bold ${theme.heading}`}>Tài khoản hiện tại không thuộc nhóm màn hình này</h2>
              <p className={`text-xs ${theme.mutedText}`}>{roleMismatchMsg}</p>
              <button
                type="button"
                onClick={() => setActiveScreen('S1')}
                className={`min-h-[44px] px-5 py-2.5 text-sm font-bold cursor-pointer ${theme.primaryBtn}`}
              >
                Đổi tài khoản tại S1
              </button>
            </div>
          )}

          {/* S1–S4: Tài khoản — trên Web desktop hiển thị giao diện Hero 2 cột kiểu Website chuyên nghiệp */}
          {['S1', 'S2', 'S3', 'S4'].includes(activeScreen) && (
            isAuthShowcase ? (
              <div className="grid grid-cols-1 @3xl:grid-cols-12 gap-8 items-center py-2 @3xl:py-6">
                <div className="hidden @3xl:block @3xl:col-span-6 space-y-6 pr-4">
                  <div className="inline-flex items-center gap-2 px-3 py-1 rounded-full bg-[#172554] text-amber-200 text-xs font-bold shadow-sm">
                    <Radio className="w-3.5 h-3.5 text-[#FDBA74]" />
                    <span>IoT Smart Locker · MQTT TLS thời gian thực</span>
                  </div>
                  <h1 className={`text-3xl @4xl:text-4xl font-extrabold tracking-tight leading-tight ${theme.heading}`}>
                    Giao nhận hàng tự động 24/7, mở tủ bằng mã OTP bảo mật
                  </h1>
                  <p className={`text-sm leading-relaxed ${theme.mutedText}`}>
                    Shipper bỏ hàng theo kích cỡ ngăn trống, hệ thống tự cấp mã OTP đa kênh và đồng bộ trực tiếp với tủ khóa thông minh ESP32 có bàn phím số, màn hình LCD và chốt khóa điện tử.
                  </p>
                  <div className="grid grid-cols-1 gap-3 pt-1">
                    {[
                      {
                        Icon: PackagePlus,
                        title: 'Cấp ngăn thông minh theo cỡ Nhỏ / Vừa / Lớn',
                        desc: 'Khóa dữ liệu chống cấp trùng khi nhiều shipper giao hàng cùng lúc.',
                      },
                      {
                        Icon: KeyRound,
                        title: 'OTP 6 số bảo mật · Mở qua Web/App hoặc Bàn phím tủ',
                        desc: 'Hiệu lực 24 giờ, dùng 1 lần, tự khóa khi nhập sai quá số lần quy định.',
                      },
                      {
                        Icon: ShieldCheck,
                        title: 'Giám sát tủ trực tuyến & Nhật ký thao tác minh bạch',
                        desc: 'Phát hiện tủ ngoại tuyến, cảnh báo cửa mở quá lâu và mở thủ công có ghi log.',
                      },
                    ].map(({ Icon, title, desc }) => (
                      <div key={title} className={`${theme.card} card-3d-interactive p-3.5 flex items-start gap-3`}>
                        <div className="w-9 h-9 rounded-xl bg-[#172554] text-[#FDBA74] flex items-center justify-center shrink-0">
                          <Icon className="w-4 h-4" />
                        </div>
                        <div>
                          <div className={`text-xs font-bold ${theme.heading}`}>{title}</div>
                          <div className={`text-xs mt-0.5 ${theme.mutedText}`}>{desc}</div>
                        </div>
                      </div>
                    ))}
                  </div>
                </div>
                <div className="@3xl:col-span-6">
                  <ScreenAuthBundle
                    key={activeScreen}
                    screenId={activeScreen}
                    theme={theme}
                    currentUser={currentUser}
                    sessionNotice={sessionNotice}
                    onAuthSuccess={handleAuthSuccess}
                    onLogout={handleLogout}
                    onNavigateScreen={setActiveScreen}
                  />
                </div>
              </div>
            ) : (
              <ScreenAuthBundle
                key={activeScreen}
                screenId={activeScreen}
                theme={theme}
                currentUser={currentUser}
                sessionNotice={sessionNotice}
                onAuthSuccess={handleAuthSuccess}
                onLogout={handleLogout}
                onNavigateScreen={setActiveScreen}
              />
            )
          )}

          {/* S5–S6: Người nhận */}
          {activeScreen === 'S5' && currentUser?.role === 'RECIPIENT' && (
            <ScreenS5RecipientOrders
              theme={theme}
              deliveries={deliveries}
              loading={deliveriesLoading}
              onRefresh={() => loadDeliveries()}
              onOpenOrderOtp={(orderId) => {
                setSelectedDeliveryId(orderId);
                setActiveScreen('S6');
              }}
            />
          )}

          {activeScreen === 'S6' && currentUser?.role === 'RECIPIENT' && (
            <ScreenS6OtpPickup
              theme={theme}
              deliveries={deliveries}
              selectedDeliveryId={selectedDeliveryId}
              onSelectDelivery={setSelectedDeliveryId}
              onRefreshDeliveries={refreshDeliveriesSilently}
            />
          )}

          {/* S7–S9: Shipper */}
          {activeScreen === 'S7' && currentUser?.role === 'COURIER' && (
            <ScreenS7ShipperDropoff
              theme={theme}
              lockers={lockers}
              loading={lockersLoading}
              onRefreshLockers={() => loadLockers()}
              onDeliveryCreated={(created) => {
                setPendingDelivery(created);
                setActiveScreen('S8');
              }}
            />
          )}

          {activeScreen === 'S8' && currentUser?.role === 'COURIER' && (
            <ScreenS8ConfirmDropoff
              theme={theme}
              pendingDelivery={pendingDelivery}
              onDeliveryUpdated={setPendingDelivery}
              onCompleted={refreshDeliveriesSilently}
              onGoToS7={() => {
                setPendingDelivery(null);
                setActiveScreen('S7');
              }}
              onGoToS9={() => {
                setPendingDelivery(null);
                setActiveScreen('S9');
              }}
            />
          )}

          {activeScreen === 'S9' && currentUser?.role === 'COURIER' && (
            <ScreenS9ShipperHistory
              theme={theme}
              deliveries={deliveries}
              loading={deliveriesLoading}
              onRefresh={() => loadDeliveries()}
              onGoToS7={() => setActiveScreen('S7')}
              onResume={(delivery) => {
                setPendingDelivery(delivery);
                setActiveScreen('S8');
              }}
            />
          )}

          {/* S10–S13: Vận hành (OPERATOR hoặc ADMIN — 100% API thật) */}
          {activeScreen === 'S10' && (currentUser?.role === 'OPERATOR' || currentUser?.role === 'ADMIN') && (
            <ScreenS10SystemStatus
              theme={theme}
              systemStatus={systemStatus}
              lockers={lockers}
              deliveries={deliveries}
              loading={systemLoading}
              onRefresh={loadSystemDashboard}
              onGoToLockerMap={(lockerId) => {
                setSelectedLockerForMap(lockerId);
                setActiveScreen('S11');
              }}
              onGoToOrders={() => setActiveScreen('S12')}
            />
          )}

          {activeScreen === 'S11' && (currentUser?.role === 'OPERATOR' || currentUser?.role === 'ADMIN') && (
            <ScreenS11LockerMap
              theme={theme}
              lockers={lockers}
              deliveries={deliveries}
              initialLockerId={selectedLockerForMap}
              loading={lockersLoading}
              onRefresh={() => {
                loadLockers();
                loadDeliveries(true);
              }}
            />
          )}

          {activeScreen === 'S12' && (currentUser?.role === 'OPERATOR' || currentUser?.role === 'ADMIN') && (
            <ScreenS12OperatorOrders
              theme={theme}
              deliveries={deliveries}
              loading={deliveriesLoading}
              onRefresh={() => loadDeliveries()}
            />
          )}

          {activeScreen === 'S13' && (currentUser?.role === 'OPERATOR' || currentUser?.role === 'ADMIN') && (
            <ScreenS13AuditLog
              theme={theme}
              auditLogs={auditLogs}
              loading={auditLoading}
              onRefresh={loadAuditLogs}
            />
          )}

          {/* S14–S15: Admin (chỉ ADMIN — 100% API thật) */}
          {activeScreen === 'S14' && currentUser?.role === 'ADMIN' && (
            <ScreenS14AdminUsers
              theme={theme}
              users={adminUsers}
              currentUserId={currentUser.id}
              loading={usersLoading}
              onRefresh={loadAdminUsers}
            />
          )}

          {activeScreen === 'S15' && currentUser?.role === 'ADMIN' && (
            <ScreenS15AdminLockers
              theme={theme}
              lockers={lockers}
              loading={lockersLoading}
              onRefresh={() => loadLockers()}
            />
          )}
          </div>
        </main>

        {/* Chân trang Website (hiển thị trên máy tính >= 1024px, dính sát đáy không hở khoảng trắng) */}
        {!IS_MOBILE_APP && (
          <footer className="hidden lg:block mt-auto bg-[#172554] text-blue-200 border-t-4 border-[#0B1120]">
            <div className="max-w-7xl mx-auto px-6 py-4 flex flex-wrap items-center justify-between gap-3 text-xs">
              <div className="flex items-center gap-2">
                <img src="/logo.png" alt="Smart Locker" className="w-6 h-6 object-contain" />
                <span className="font-bold text-white">Smart Locker</span>
                <span className="text-blue-300">· Hệ thống tủ khóa thông minh IoT</span>
              </div>
              <div className="flex items-center gap-4 text-blue-300">
                <span>Web PWA</span>
                <span>·</span>
                <span>Android App</span>
                <span>·</span>
                <span>Desktop Windows</span>
                <span>·</span>
                <span>ESP32 MQTT TLS</span>
              </div>
            </div>
          </footer>
        )}

        {/* Thanh điều hướng dưới cùng chỉ hiện trên màn hình nhỏ (< 1024px) */}
        <nav
          className="lg:hidden fixed bottom-0 inset-x-0 flex overflow-x-auto z-20"
          aria-label="Điều hướng di động"
        >
          <div className={`flex w-full ${theme.bottomNavBg}`}>
            {navScreens.map(({ id, shortLabel, Icon }) => {
              const isActive = activeScreen === id;
              const cleanShort = shortLabel.replace(/^S\d+\s*·\s*/, '');
              return (
                <button
                  key={id}
                  type="button"
                  onClick={() => setActiveScreen(id)}
                  className={`flex-1 min-w-[68px] min-h-[56px] px-1 flex flex-col items-center justify-center gap-1 text-[11px] font-semibold cursor-pointer ${
                    isActive ? theme.bottomNavActive : theme.bottomNavIdle
                  }`}
                >
                  <Icon className="w-4 h-4 shrink-0" aria-hidden="true" />
                  <span className="truncate max-w-full">{cleanShort}</span>
                </button>
              );
            })}
          </div>
        </nav>
      </div>
    </div>
  );
}
