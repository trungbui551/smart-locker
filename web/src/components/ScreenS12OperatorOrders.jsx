import { useState } from 'react';
import {
  AlertTriangle,
  CheckCircle2,
  Clock,
  RefreshCw,
  Unlock,
} from 'lucide-react';
import { deliveryApi, operatorApi } from '../api/client';
import { DELIVERY_STATUS_LABELS, deliveryBadgeClass } from '../data/labels';
import { getSizeLabel } from '../data/mockData';
import { useCommandStatus } from '../hooks/useCommandStatus';

function formatTime(iso) {
  if (!iso) return '—';
  try {
    return new Date(iso).toLocaleString('vi-VN', { hour12: false });
  } catch {
    return iso;
  }
}

/**
 * Màn hình S12 — Quản lý đơn hàng & Hỗ trợ sự cố (dữ liệu thật từ GET /api/deliveries/my)
 * Hỗ trợ cấp lại OTP mới (POST /api/deliveries/{id}/otp/resend) và mở ngăn lấy hàng quá hạn 72h để trả lại, và xử lý đơn shipper gửi dở (mở lại / xác nhận / hủy).
 */
export default function ScreenS12OperatorOrders({
  theme: t,
  deliveries,
  loading,
  onRefresh,
}) {
  const [filter, setFilter] = useState('ALL');
  const [busyId, setBusyId] = useState(null);
  const [notice, setNotice] = useState(null);

  const filtered = deliveries.filter((d) => {
    if (filter === 'ALL') return true;
    if (filter === 'CLOSED') return d.status === 'CANCELLED' || d.status === 'RETURNED';
    return d.status === filter;
  });

  // Theo dõi lệnh mở ngăn vừa gửi để báo nhân viên biết tủ có thật sự mở hay không
  const [openCommand, setOpenCommand] = useState(null);
  useCommandStatus(openCommand?.correlationId, (cmd) => {
    const place = `${cmd.lockerId} · Ngăn #${cmd.compartmentNumber}`;
    if (cmd.status === 'OPENED') setNotice({ type: 'success', text: `${place} đã mở. Xử lý hàng xong hãy đóng cửa để hoàn tất.` });
    if (cmd.status === 'CLOSED') setNotice({ type: 'success', text: `${place} đã đóng cửa, đơn #${cmd.deliveryId} đã được cập nhật.` });
    if (cmd.status === 'TIMED_OUT') setNotice({ type: 'error', text: `Quá 10 giây ${place} chưa báo mở cửa. Hãy kiểm tra tủ rồi thử lại.` });
    if (cmd.status === 'FAULT') setNotice({ type: 'error', text: `Tủ báo lỗi tại ${place}.` });
    onRefresh();
  });

  // Chạy một thao tác trên đơn rồi hiện kết quả và tải lại danh sách
  const runAction = async (d, action, successText) => {
    setBusyId(d.id);
    setNotice(null);
    try {
      const result = await action();
      setNotice({ type: 'success', text: successText });
      if (result?.correlationId) setOpenCommand({ correlationId: result.correlationId });
      onRefresh();
    } catch (err) {
      setNotice({ type: 'error', text: err.message });
    } finally {
      setBusyId(null);
    }
  };

  const handleResetOtp = (d) =>
    runAction(d, () => deliveryApi.resendOtp(d.id), `Đã cấp mã OTP mới cho đơn #${d.id} và gửi lại cho người nhận.`);

  const handleRetrieve = (d) =>
    runAction(
      d,
      () => operatorApi.retrieveExpired(d.id),
      `Đã gửi lệnh mở ${d.lockerId} · Ngăn #${d.compartmentNumber}. Lấy hàng ra rồi đóng cửa, đơn #${d.id} sẽ chuyển sang "Đã trả lại".`
    );

  const handleReopen = (d) =>
    runAction(d, () => deliveryApi.reopen(d.id), `Đã gửi lệnh mở lại ${d.lockerId} · Ngăn #${d.compartmentNumber} cho đơn #${d.id}.`);

  const handleConfirmReady = (d) => {
    if (!window.confirm(`Xác nhận hàng của đơn #${d.id} đã nằm trong ngăn và cửa đã đóng?`)) return;
    runAction(
      d,
      async () => {
        await deliveryApi.markReady(d.id);
      },
      `Đơn #${d.id} đã chuyển sang chờ nhận và phát hành OTP.`
    );
  };

  const handleCancel = (d) => {
    if (!window.confirm(`Hủy đơn #${d.id}? Hãy chắc chắn ngăn #${d.compartmentNumber} không còn hàng.`)) return;
    runAction(
      d,
      async () => {
        await deliveryApi.cancel(d.id);
      },
      `Đã hủy đơn #${d.id} và trả lại ngăn #${d.compartmentNumber}.`
    );
  };

  return (
    <div className="space-y-4">
      <div className={`${t.card} p-4 flex flex-wrap items-center justify-between gap-2`}>
        <div className="flex flex-wrap gap-2">
          {[
            { key: 'ALL', label: `Tất cả (${deliveries.length})` },
            { key: 'READY', label: `Chờ nhận (${deliveries.filter((d) => d.status === 'READY').length})` },
            { key: 'STORING', label: `Đang bỏ hàng (${deliveries.filter((d) => d.status === 'STORING').length})` },
            { key: 'EXPIRED', label: `Quá hạn 72h (${deliveries.filter((d) => d.status === 'EXPIRED').length})` },
            { key: 'PICKED_UP', label: `Đã nhận (${deliveries.filter((d) => d.status === 'PICKED_UP').length})` },
            { key: 'CLOSED', label: `Đã hủy / trả lại (${deliveries.filter((d) => d.status === 'CANCELLED' || d.status === 'RETURNED').length})` },
          ].map((tab) => (
            <button
              key={tab.key}
              type="button"
              onClick={() => setFilter(tab.key)}
              className={`min-h-[40px] px-3.5 py-1.5 text-xs font-bold cursor-pointer ${
                filter === tab.key ? t.primaryBtn : t.secondaryBtn
              }`}
            >
              {tab.label}
            </button>
          ))}
        </div>

        <button
          type="button"
          onClick={onRefresh}
          disabled={loading}
          className={`min-h-[40px] px-3.5 py-1.5 text-xs font-bold inline-flex items-center gap-1.5 cursor-pointer disabled:opacity-50 ${t.subtleBtn}`}
        >
          <RefreshCw className={`w-3.5 h-3.5 ${loading ? 'animate-spin' : ''}`} />
          Làm mới
        </button>
      </div>

      {notice && (
        <div
          className={`p-3.5 rounded-xl border text-xs font-medium ${
            notice.type === 'error' ? t.alertError : t.alertSuccess
          }`}
        >
          {notice.text}
        </div>
      )}

      {filtered.length === 0 ? (
        <div className={`${t.card} p-8 text-center text-sm ${t.mutedText}`}>
          Chưa có đơn hàng nào ở trạng thái này.
        </div>
      ) : (
        <div className="space-y-3">
          {filtered.map((d) => (
            <div
              key={d.id}
              className={`${t.card} p-4 @2xl:p-5 flex flex-col @3xl:flex-row @3xl:items-center justify-between gap-4`}
            >
              <div className="space-y-1.5">
                <div className="flex flex-wrap items-center gap-2">
                  <span className={`font-mono-code font-bold text-sm ${t.heading}`}>Đơn #{d.id}</span>
                  <span className={`text-xs font-semibold px-2 py-0.5 rounded-md ${t.sizeTag}`}>
                    {d.lockerId} · Ngăn #{d.compartmentNumber} · Cỡ {getSizeLabel(d.packageSize)}
                  </span>
                  <span
                    className={`inline-flex items-center gap-1 px-2.5 py-0.5 rounded-full text-xs font-bold ${deliveryBadgeClass(t, d.status)}`}
                  >
                    {d.status === 'EXPIRED' && <AlertTriangle className="w-3 h-3" aria-hidden="true" />}
                    {d.status === 'PICKED_UP' && <CheckCircle2 className="w-3 h-3" aria-hidden="true" />}
                    {DELIVERY_STATUS_LABELS[d.status] || d.status}
                  </span>
                </div>

                <div className={`text-sm font-semibold ${t.bodyText}`}>
                  Người nhận: {d.recipientFullName} ({d.recipientUsername}) · Shipper: {d.courierFullName}
                </div>
                <div className={`text-xs ${t.mutedText} flex flex-wrap items-center gap-2`}>
                  <Clock className="w-3.5 h-3.5" aria-hidden="true" />
                  <span>Tạo lúc: {formatTime(d.createdAt)}</span>
                  <span>· Hạn lưu: {formatTime(d.expiresAt)}</span>
                </div>
              </div>

              <div className="flex flex-wrap gap-2 @3xl:shrink-0">
                {d.status === 'READY' && (
                  <button
                    type="button"
                    disabled={busyId === d.id}
                    onClick={() => handleResetOtp(d)}
                    className={`min-h-[42px] px-3.5 py-2 text-xs font-bold inline-flex items-center gap-1.5 cursor-pointer disabled:opacity-50 ${t.softActionBtn}`}
                  >
                    <RefreshCw className={`w-3.5 h-3.5 ${busyId === d.id ? 'animate-spin' : ''}`} aria-hidden="true" />
                    Cấp lại OTP / Mở khóa
                  </button>
                )}
                {d.status === 'EXPIRED' && (
                  <button
                    type="button"
                    disabled={busyId === d.id}
                    onClick={() => handleRetrieve(d)}
                    className={`min-h-[42px] px-3.5 py-2 text-xs font-bold inline-flex items-center gap-1.5 cursor-pointer disabled:opacity-50 ${t.primaryBtn}`}
                  >
                    <Unlock className="w-3.5 h-3.5" aria-hidden="true" />
                    Mở ngăn lấy hàng quá hạn
                  </button>
                )}
                {d.status === 'STORING' && (
                  <>
                    <button
                      type="button"
                      disabled={busyId === d.id}
                      onClick={() => handleReopen(d)}
                      className={`min-h-[42px] px-3.5 py-2 text-xs font-bold inline-flex items-center gap-1.5 cursor-pointer disabled:opacity-50 ${t.primaryBtn}`}
                    >
                      <Unlock className="w-3.5 h-3.5" aria-hidden="true" />
                      Mở lại ngăn
                    </button>
                    <button
                      type="button"
                      disabled={busyId === d.id}
                      onClick={() => handleConfirmReady(d)}
                      className={`min-h-[42px] px-3.5 py-2 text-xs font-bold cursor-pointer disabled:opacity-50 ${t.softActionBtn}`}
                    >
                      Xác nhận đã có hàng
                    </button>
                    <button
                      type="button"
                      disabled={busyId === d.id}
                      onClick={() => handleCancel(d)}
                      className={`min-h-[42px] px-3.5 py-2 text-xs font-bold cursor-pointer disabled:opacity-50 ${t.secondaryBtn}`}
                    >
                      Hủy đơn
                    </button>
                  </>
                )}
              </div>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
