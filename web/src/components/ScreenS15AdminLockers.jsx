import { useState } from 'react';
import { Box, Plus, RefreshCw, Settings } from 'lucide-react';
import { adminApi } from '../api/client';
import { COMPARTMENT_STATUS_LABELS } from '../data/labels';
import { PACKAGE_SIZES, getSizeLabel } from '../data/mockData';

// Gợi ý mã tủ L01, L02... nhỏ nhất chưa dùng
function nextLockerId(lockers) {
  const used = new Set(lockers.map((l) => l.id));
  let n = 1;
  while (used.has(`L${String(n).padStart(2, '0')}`)) n += 1;
  return `L${String(n).padStart(2, '0')}`;
}

/**
 * Màn hình S15 — Quản lý cấu hình Tủ & Ngăn (chỉ dành cho Admin — nối API thật /api/admin/lockers)
 */
export default function ScreenS15AdminLockers({
  theme: t,
  lockers,
  loading,
  onRefresh,
}) {
  // null = chưa tự nhập, dùng mã gợi ý (danh sách tủ tải về sau khi màn hình đã hiện)
  const [typedId, setTypedId] = useState(null);
  const newId = typedId ?? nextLockerId(lockers);
  const [newName, setNewName] = useState('');
  const [newLocation, setNewLocation] = useState('');
  const [editingLockerId, setEditingLockerId] = useState(lockers[0]?.id || '');
  const [newCompSize, setNewCompSize] = useState('MEDIUM');
  const [submitting, setSubmitting] = useState(false);
  const [feedback, setFeedback] = useState(null);

  const activeLocker = lockers.find((l) => l.id === editingLockerId) || lockers[0];

  const handleAddLocker = async (e) => {
    e.preventDefault();
    if (!newId.trim() || !newName.trim()) return;
    setSubmitting(true);
    setFeedback(null);
    const idUpper = newId.trim().toUpperCase();
    try {
      await adminApi.createLocker({
        id: idUpper,
        name: newName.trim(),
        location: newLocation.trim(),
      });
      setEditingLockerId(idUpper);
      setFeedback({
        type: 'success',
        text: `Đã tạo tủ mới ${idUpper} (gồm 6 ngăn mặc định đủ 3 cỡ Nhỏ/Vừa/Lớn) và ghi Nhật ký (S13).`,
      });
      setTypedId(null);
      setNewName('');
      setNewLocation('');
      onRefresh();
    } catch (err) {
      setFeedback({ type: 'error', text: err.message });
    } finally {
      setSubmitting(false);
    }
  };

  const handleAddCompartment = async () => {
    if (!activeLocker) return;
    setSubmitting(true);
    setFeedback(null);
    try {
      await adminApi.addCompartment(activeLocker.id, newCompSize);
      setFeedback({
        type: 'success',
        text: `Đã thêm ngăn mới cỡ ${getSizeLabel(newCompSize)} cho tủ ${activeLocker.id}.`,
      });
      onRefresh();
    } catch (err) {
      setFeedback({ type: 'error', text: err.message });
    } finally {
      setSubmitting(false);
    }
  };

  const handleUpdateSize = async (compNumber, nextSize) => {
    if (!activeLocker) return;
    setFeedback(null);
    try {
      await adminApi.updateCompartmentSize(activeLocker.id, compNumber, nextSize);
      setFeedback({
        type: 'success',
        text: `Đã đổi kích cỡ ${activeLocker.id} · Ngăn #${compNumber} sang cỡ ${getSizeLabel(nextSize)}.`,
      });
      onRefresh();
    } catch (err) {
      setFeedback({ type: 'error', text: err.message });
    }
  };

  // Sửa tên và vị trí tủ: info = null nghĩa là không ở chế độ sửa
  const [info, setInfo] = useState(null);

  const handleSaveInfo = async (e) => {
    e.preventDefault();
    setSubmitting(true);
    setFeedback(null);
    try {
      await adminApi.updateLocker(activeLocker.id, { name: info.name.trim(), location: info.location.trim() });
      setFeedback({ type: 'success', text: `Đã cập nhật thông tin tủ ${activeLocker.id}.` });
      setInfo(null);
      onRefresh();
    } catch (err) {
      setFeedback({ type: 'error', text: err.message });
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="grid grid-cols-1 @4xl:grid-cols-12 gap-5 items-start">
      {/* Thêm tủ mới */}
      <form onSubmit={handleAddLocker} className={`@4xl:col-span-4 ${t.card} p-5 space-y-3.5`}>
        <div className="flex items-center gap-2">
          <Plus className={`w-5 h-5 ${t.accentText}`} aria-hidden="true" />
          <h2 className={`text-base font-bold ${t.heading}`}>Thêm tủ khóa mới</h2>
        </div>

        <div>
          <label htmlFor="lk-id" className={`block text-xs font-semibold mb-1 ${t.bodyText}`}>
            Mã tủ MQTT (lockerId) *
          </label>
          <input
            id="lk-id"
            type="text"
            required
            minLength={2}
            maxLength={20}
            pattern="[A-Za-z0-9_\-]+"
            title="Chỉ gồm chữ không dấu, số, - và _"
            value={newId}
            onChange={(e) => setTypedId(e.target.value)}
            placeholder="L03"
            className={`w-full min-h-[42px] px-3 py-2 text-sm font-mono-code focus:outline-none ${t.input}`}
          />
        </div>
        <div>
          <label htmlFor="lk-name" className={`block text-xs font-semibold mb-1 ${t.bodyText}`}>
            Tên tủ *
          </label>
          <input
            id="lk-name"
            type="text"
            required
            value={newName}
            onChange={(e) => setNewName(e.target.value)}
            placeholder="Tủ Sảnh C — Thư viện"
            className={`w-full min-h-[42px] px-3 py-2 text-sm focus:outline-none ${t.input}`}
          />
        </div>
        <div>
          <label htmlFor="lk-loc" className={`block text-xs font-semibold mb-1 ${t.bodyText}`}>
            Vị trí đặt tủ
          </label>
          <input
            id="lk-loc"
            type="text"
            value={newLocation}
            onChange={(e) => setNewLocation(e.target.value)}
            placeholder="Tầng trệt cổng chính"
            className={`w-full min-h-[42px] px-3 py-2 text-sm focus:outline-none ${t.input}`}
          />
        </div>

        <button
          type="submit"
          disabled={submitting}
          className={`w-full min-h-[46px] px-4 py-2.5 text-sm inline-flex items-center justify-center gap-2 cursor-pointer disabled:opacity-50 ${t.primaryBtn}`}
        >
          <Box className="w-4 h-4" aria-hidden="true" />
          {submitting ? 'Đang tạo tủ...' : 'Thêm tủ (6 ngăn mặc định)'}
        </button>

        {feedback && (
          <div
            className={`p-3 rounded-xl border text-xs font-medium ${
              feedback.type === 'error' ? t.alertError : t.alertSuccess
            }`}
          >
            {feedback.text}
          </div>
        )}
      </form>

      {/* Cấu hình ngăn cho tủ đang chọn */}
      <div className={`@4xl:col-span-8 ${t.card} p-5 space-y-4`}>
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <Settings className={`w-5 h-5 ${t.accentText}`} aria-hidden="true" />
            <h2 className={`text-base font-bold ${t.heading}`}>Cấu hình kích cỡ từng ngăn</h2>
          </div>
          <div className="flex flex-wrap items-center gap-1.5">
            {lockers.map((l) => (
              <button
                key={l.id}
                type="button"
                onClick={() => {
                  setEditingLockerId(l.id);
                  setInfo(null);
                }}
                className={`min-h-[38px] px-3 py-1.5 text-xs font-bold cursor-pointer ${
                  l.id === activeLocker?.id ? t.primaryBtn : t.secondaryBtn
                }`}
              >
                {l.id}
              </button>
            ))}
            <button
              type="button"
              onClick={onRefresh}
              disabled={loading}
              aria-label="Làm mới danh sách tủ"
              className={`min-h-[38px] px-2.5 py-1.5 text-xs font-bold inline-flex items-center gap-1 cursor-pointer disabled:opacity-50 ${t.subtleBtn}`}
            >
              <RefreshCw className={`w-3.5 h-3.5 ${loading ? 'animate-spin' : ''}`} />
            </button>
          </div>
        </div>

        {!activeLocker ? (
          <div className={`text-xs ${t.mutedText}`}>Chưa có tủ khóa nào trong CSDL.</div>
        ) : (
          <>
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div>
                <div className={`text-sm font-bold ${t.heading}`}>
                  {activeLocker.id} — {activeLocker.name} ({(activeLocker.compartments || []).length}/9 ngăn)
                </div>
                <div className={`text-xs ${t.mutedText}`}>
                  {activeLocker.location || 'Chưa cập nhật vị trí'} ·{' '}
                  <button
                    type="button"
                    onClick={() => setInfo({ name: activeLocker.name, location: activeLocker.location || '' })}
                    className={`font-bold hover:underline cursor-pointer ${t.accentText}`}
                  >
                    Sửa tên / vị trí
                  </button>
                </div>
              </div>
              {(activeLocker.compartments || []).length < 9 && (
                <div className="flex items-center gap-2">
                  <select
                    aria-label="Cỡ ngăn muốn thêm"
                    value={newCompSize}
                    onChange={(e) => setNewCompSize(e.target.value)}
                    className={`min-h-[38px] px-2.5 py-1 text-xs font-semibold cursor-pointer ${t.input}`}
                  >
                    {PACKAGE_SIZES.map((sz) => (
                      <option key={sz.code} value={sz.code}>
                        Cỡ {sz.label}
                      </option>
                    ))}
                  </select>
                  <button
                    type="button"
                    disabled={submitting}
                    onClick={handleAddCompartment}
                    className={`min-h-[38px] px-3 py-1.5 text-xs font-bold inline-flex items-center gap-1 cursor-pointer disabled:opacity-50 ${t.softActionBtn}`}
                  >
                    <Plus className="w-3.5 h-3.5" aria-hidden="true" />
                    Thêm ngăn #{(activeLocker.compartments || []).length + 1}
                  </button>
                </div>
              )}
            </div>

            {info && (
              <form onSubmit={handleSaveInfo} className={`${t.subCard} p-3.5 flex flex-col @2xl:flex-row gap-2`}>
                <input
                  type="text"
                  required
                  maxLength={120}
                  aria-label="Tên tủ mới"
                  value={info.name}
                  onChange={(e) => setInfo({ ...info, name: e.target.value })}
                  className={`flex-1 min-h-[42px] px-3 py-2 text-sm focus:outline-none ${t.input}`}
                />
                <input
                  type="text"
                  maxLength={255}
                  aria-label="Vị trí tủ mới"
                  placeholder="Vị trí đặt tủ"
                  value={info.location}
                  onChange={(e) => setInfo({ ...info, location: e.target.value })}
                  className={`flex-1 min-h-[42px] px-3 py-2 text-sm focus:outline-none ${t.input}`}
                />
                <button type="submit" disabled={submitting} className={`min-h-[42px] px-4 py-2 text-xs cursor-pointer disabled:opacity-50 ${t.primaryBtn}`}>
                  Lưu
                </button>
                <button type="button" onClick={() => setInfo(null)} className={`min-h-[42px] px-4 py-2 text-xs cursor-pointer ${t.secondaryBtn}`}>
                  Bỏ qua
                </button>
              </form>
            )}

            <div className="grid grid-cols-1 @2xl:grid-cols-2 @3xl:grid-cols-3 gap-3">
              {(activeLocker.compartments || []).map((c) => (
                <div key={c.number} className={`${t.subCard} p-3.5 space-y-2`}>
                  <div className="flex items-center justify-between">
                    <span className={`font-mono-code font-extrabold text-sm ${t.heading}`}>
                      Ngăn #{c.number}
                    </span>
                    <span className={`text-[11px] font-semibold px-2 py-0.5 rounded-full ${t.sizeTag}`}>
                      {COMPARTMENT_STATUS_LABELS[c.status] || c.status}
                    </span>
                  </div>
                  <select
                    aria-label={`Kích cỡ ngăn ${c.number}`}
                    value={c.size}
                    disabled={c.status === 'OCCUPIED'}
                    title={c.status === 'OCCUPIED' ? 'Không đổi được cỡ khi ngăn đang chứa hàng' : ''}
                    onChange={(e) => handleUpdateSize(c.number, e.target.value)}
                    className={`w-full min-h-[38px] px-2.5 py-1 text-xs font-semibold cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed ${t.input}`}
                  >
                    {PACKAGE_SIZES.map((sz) => (
                      <option key={sz.code} value={sz.code}>
                        Cỡ {sz.label}
                      </option>
                    ))}
                  </select>
                </div>
              ))}
            </div>
          </>
        )}
      </div>
    </div>
  );
}
