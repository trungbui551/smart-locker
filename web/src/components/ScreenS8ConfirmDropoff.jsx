import { useEffect, useState } from 'react';
import {
  AlertTriangle,
  ArrowRight,
  Box,
  CheckCircle2,
  Clock,
  DoorClosed,
  DoorOpen,
  History,
  Radio,
  RotateCcw,
  XCircle,
} from 'lucide-react';
import { deliveryApi } from '../api/client';
import { getSizeLabel } from '../data/mockData';
import { useCommandStatus } from '../hooks/useCommandStatus';

/**
 * Màn hình S8 — Theo dõi trực tiếp trạng thái mở/đóng cửa tủ sau khi Shipper cấp ngăn (M6)
 * Tủ không phản hồi thì shipper có thể mở lại ngăn, xác nhận thủ công hoặc hủy đơn để không bị kẹt ngăn.
 */
export default function ScreenS8ConfirmDropoff({
  theme: t,
  pendingDelivery,
  onDeliveryUpdated,
  onCompleted,
  onGoToS7,
  onGoToS9,
}) {
  const [busy, setBusy] = useState(false);
  const [errMsg, setErrMsg] = useState('');
  // Trạng thái đơn lấy từ Backend: đơn có thể hoàn tất hoặc bị hủy từ nơi khác (ví dụ nhân viên hỗ trợ)
  const [orderStatus, setOrderStatus] = useState('STORING');

  const deliveryId = pendingDelivery?.id;
  const lastCommandStatus = useCommandStatus(pendingDelivery?.correlationId);

  useEffect(() => {
    setErrMsg('');
    setOrderStatus('STORING');
  }, [deliveryId]);

  useEffect(() => {
    if (!deliveryId || orderStatus !== 'STORING') return undefined;
    const timer = setInterval(async () => {
      try {
        const fresh = await deliveryApi.getOne(deliveryId);
        setOrderStatus(fresh.status);
        if (fresh.status !== 'STORING') onCompleted();
      } catch {
        // Giữ nguyên trạng thái chờ nếu mạng chập chờn
      }
    }, 1500);
    return () => clearInterval(timer);
  }, [deliveryId, orderStatus, onCompleted]);

  const isDone = !['STORING', 'CANCELLED'].includes(orderStatus);
  const isCancelled = orderStatus === 'CANCELLED';
  const cmdStatus = isDone ? 'CLOSED' : lastCommandStatus;

  if (!pendingDelivery) {
    return (
      <div className={`${t.card} p-8 text-center max-w-xl mx-auto space-y-4`}>
        <Box className={`w-12 h-12 ${t.accentText} mx-auto`} aria-hidden="true" />
        <div>
          <h2 className={`text-lg font-bold ${t.heading}`}>Chưa có ngăn nào đang chờ bỏ hàng</h2>
          <p className={`text-sm ${t.mutedText} mt-1`}>
            Tạo đơn mới ở <strong>S7</strong>, hoặc mở lại đơn đang gửi dở trong <strong>S9 (Lịch sử gửi)</strong>.
          </p>
        </div>
        <button
          type="button"
          onClick={onGoToS7}
          className={`min-h-[44px] px-5 py-2.5 text-sm font-semibold inline-flex items-center gap-2 cursor-pointer ${t.blueBtn}`}
        >
          Sang S7 tạo đơn mới <ArrowRight className="w-4 h-4" aria-hidden="true" />
        </button>
      </div>
    );
  }

  // Chạy một thao tác rồi cập nhật đơn; lỗi (nếu có) hiện ngay dưới các nút
  const runAction = async (action) => {
    setBusy(true);
    setErrMsg('');
    try {
      await action();
    } catch (err) {
      setErrMsg(err.message);
    } finally {
      setBusy(false);
    }
  };

  const handleReopen = () =>
    runAction(async () => onDeliveryUpdated(await deliveryApi.reopen(deliveryId)));

  const handleConfirmReady = () =>
    runAction(async () => {
      await deliveryApi.markReady(deliveryId);
      setOrderStatus('READY');
      onCompleted();
    });

  const handleCancel = () => {
    if (!window.confirm(`Hủy đơn #${deliveryId}? Hãy chắc chắn bạn chưa để hàng trong ngăn.`)) return;
    runAction(async () => {
      await deliveryApi.cancel(deliveryId);
      setOrderStatus('CANCELLED');
      onCompleted();
    });
  };

  const reopenButton = (
    <button
      type="button"
      disabled={busy}
      onClick={handleReopen}
      className={`min-h-[44px] px-4 py-2 text-xs font-bold inline-flex items-center gap-1.5 cursor-pointer disabled:opacity-50 ${t.primaryBtn}`}
    >
      <RotateCcw className="w-4 h-4" aria-hidden="true" />
      Mở lại ngăn
    </button>
  );
  const confirmButton = (
    <button
      type="button"
      disabled={busy}
      onClick={handleConfirmReady}
      className={`min-h-[44px] px-4 py-2 text-xs font-bold cursor-pointer disabled:opacity-50 ${t.blueBtn}`}
    >
      Tôi đã bỏ hàng và đóng cửa
    </button>
  );
  const cancelButton = (
    <button
      type="button"
      disabled={busy}
      onClick={handleCancel}
      className={`min-h-[44px] px-4 py-2 text-xs font-bold inline-flex items-center gap-1.5 cursor-pointer disabled:opacity-50 ${t.secondaryBtn}`}
    >
      <XCircle className="w-4 h-4" aria-hidden="true" />
      Hủy đơn này
    </button>
  );

  if (isCancelled) {
    return (
      <div className={`${t.card} p-8 text-center max-w-xl mx-auto space-y-4`}>
        <XCircle className={`w-12 h-12 ${t.accentText} mx-auto`} aria-hidden="true" />
        <div>
          <h2 className={`text-lg font-bold ${t.heading}`}>Đơn #{deliveryId} đã được hủy</h2>
          <p className={`text-sm ${t.mutedText} mt-1`}>
            Ngăn #{pendingDelivery.compartmentNumber} của tủ {pendingDelivery.lockerId} đã được trả lại.
          </p>
        </div>
        <button
          type="button"
          onClick={onGoToS7}
          className={`min-h-[44px] px-5 py-2.5 text-sm font-semibold inline-flex items-center gap-2 cursor-pointer ${t.primaryBtn}`}
        >
          Gửi đơn khác (S7) <ArrowRight className="w-4 h-4" aria-hidden="true" />
        </button>
      </div>
    );
  }

  return (
    <div className="max-w-3xl mx-auto space-y-5">
      <div className={`${t.card} p-4 @2xl:p-6`}>
        <div className={`flex flex-col @2xl:flex-row @2xl:items-center justify-between gap-4 pb-5 border-b ${t.divider}`}>
          <div className="min-w-0">
            <span className={`inline-flex items-center gap-1.5 text-xs font-semibold px-3 py-1 rounded-full border max-w-full truncate ${t.pill}`}>
              <Radio className="w-3.5 h-3.5 shrink-0" aria-hidden="true" />
              <span className="truncate">MQTT: <span className="font-mono-code">{pendingDelivery.correlationId}</span></span>
            </span>
            <h2 className={`text-xl font-bold ${t.heading} mt-2`}>
              Đơn #{pendingDelivery.id} · {pendingDelivery.lockerId} — {pendingDelivery.lockerName}
            </h2>
            <p className={`text-sm ${t.mutedText} mt-0.5`}>
              Người nhận: <strong className={t.bodyText}>{pendingDelivery.recipientFullName}</strong> (@{pendingDelivery.recipientUsername})
            </p>
          </div>
          <div className={`${t.compHighlight} px-5 py-3 text-center shrink-0`}>
            <div className={`text-xs font-semibold ${t.compHighlightLabel}`}>Ngăn được cấp</div>
            <div className={`text-4xl font-extrabold font-mono-code leading-tight ${t.compHighlightNum}`}>
              #{pendingDelivery.compartmentNumber}
            </div>
            <div className={`text-xs font-bold ${t.compHighlightSub}`}>
              Cỡ {getSizeLabel(pendingDelivery.packageSize)}
            </div>
          </div>
        </div>

        {/* Tiến trình 3 bước live theo MQTT */}
        <div className="grid grid-cols-1 @2xl:grid-cols-3 gap-3 py-5">
          <div className={`p-3.5 rounded-xl border ${t.alertSuccess}`}>
            <div className="flex items-center gap-2 text-xs font-bold">
              <CheckCircle2 className="w-4 h-4" aria-hidden="true" />
              1. Đã gửi lệnh MQTT
            </div>
            <p className="text-xs mt-1 font-mono-code opacity-90">
              locker/{pendingDelivery.lockerId}/cmd/open
            </p>
          </div>

          <div
            className={`p-3.5 rounded-xl border ${
              cmdStatus === 'OPENED' || cmdStatus === 'CLOSED'
                ? t.alertSuccess
                : cmdStatus === 'TIMED_OUT' || cmdStatus === 'FAULT'
                ? t.alertError
                : t.alertInfo
            }`}
          >
            <div className="flex items-center gap-2 text-xs font-bold">
              {cmdStatus === 'OPENED' || cmdStatus === 'CLOSED' ? (
                <CheckCircle2 className="w-4 h-4" aria-hidden="true" />
              ) : cmdStatus === 'TIMED_OUT' || cmdStatus === 'FAULT' ? (
                <AlertTriangle className="w-4 h-4" aria-hidden="true" />
              ) : (
                <Clock className="w-4 h-4" aria-hidden="true" />
              )}
              2. Cảm biến mở cửa
            </div>
            <p className="text-xs mt-1 opacity-90">
              {cmdStatus === 'PENDING_OPEN' && 'Đang chờ tủ báo mở cửa (tối đa 10 giây)...'}
              {cmdStatus === 'OPENED' && 'Tủ đã mở khóa (LED sáng + Servo 90°)'}
              {cmdStatus === 'CLOSED' && 'Đã xác nhận mở & đóng cửa'}
              {cmdStatus === 'TIMED_OUT' && 'Quá 10 giây không nhận phản hồi'}
              {cmdStatus === 'FAULT' && 'Tủ báo lỗi ở ngăn này'}
            </p>
          </div>

          <div
            className={`p-3.5 rounded-xl border ${
              cmdStatus === 'CLOSED'
                ? t.alertSuccess
                : cmdStatus === 'OPENED'
                ? t.alertWarn
                : `${t.subCard} ${t.mutedText}`
            }`}
          >
            <div className="flex items-center gap-2 text-xs font-bold">
              {cmdStatus === 'CLOSED' ? <CheckCircle2 className="w-4 h-4" aria-hidden="true" /> : <DoorClosed className="w-4 h-4" aria-hidden="true" />}
              3. Đóng cửa &amp; Gửi OTP
            </div>
            <p className="text-xs mt-1 opacity-90">
              {cmdStatus === 'CLOSED' ? 'Đơn chờ nhận · OTP hạn 24 giờ' : 'Chờ bạn bỏ hàng và đóng cửa'}
            </p>
          </div>
        </div>

        {cmdStatus === 'OPENED' && (
          <div className={`p-5 rounded-xl border-2 space-y-3 ${t.alertWarn}`}>
            <div className="flex items-center gap-2 font-bold">
              <DoorOpen className="w-5 h-5" aria-hidden="true" />
              Ngăn #{pendingDelivery.compartmentNumber} đang mở!
            </div>
            <p className="text-xs">
              Hãy bỏ hàng vào rồi đóng cửa (nút <strong>XANH LÁ</strong> trên mạch Wokwi). Khi tủ báo đã đóng, hệ thống tự chuyển đơn sang chờ nhận và gửi OTP cho người nhận.
            </p>
            <div className="flex flex-wrap items-center gap-2">
              <span className="text-xs">Đã đóng cửa mà màn hình không đổi?</span>
              {confirmButton}
            </div>
          </div>
        )}

        {cmdStatus === 'TIMED_OUT' && (
          <div className={`p-5 rounded-xl border-2 space-y-3 ${t.alertError}`}>
            <div className="flex items-center gap-2 font-bold">
              <AlertTriangle className="w-5 h-5" aria-hidden="true" />
              Quá 10 giây tủ {pendingDelivery.lockerId} chưa báo mở cửa
            </div>
            <p className="text-xs">
              Kiểm tra tủ có đang hoạt động không (tab Wokwi của tủ phải đang bấm Play), rồi bấm mở lại. Nếu tủ vẫn không mở, hãy hủy đơn và gửi ở tủ khác.
            </p>
            <div className="flex flex-wrap gap-2">
              {reopenButton}
              {cancelButton}
            </div>
          </div>
        )}

        {cmdStatus === 'FAULT' && (
          <div className={`p-5 rounded-xl border-2 space-y-3 ${t.alertError}`}>
            <div className="flex items-center gap-2 font-bold">
              <AlertTriangle className="w-5 h-5" aria-hidden="true" />
              Tủ báo lỗi ở ngăn #{pendingDelivery.compartmentNumber}
            </div>
            <p className="text-xs">
              Nếu cửa đang mở và hàng đã ở trong ngăn, hãy đóng cửa lại rồi xác nhận. Nếu cửa không mở được, hãy hủy đơn và gửi lại để được cấp ngăn khác.
            </p>
            <div className="flex flex-wrap gap-2">
              {confirmButton}
              {cancelButton}
            </div>
          </div>
        )}

        {cmdStatus === 'CLOSED' && !isDone && (
          <div className={`p-5 rounded-xl border-2 text-sm font-semibold ${t.alertInfo}`}>
            Cửa đã đóng, đang phát hành mã OTP cho người nhận...
          </div>
        )}

        {isDone && (
          <div className={`p-5 rounded-xl border-2 space-y-3 ${t.alertSuccess}`}>
            <div className="flex items-center gap-2 font-bold">
              <CheckCircle2 className="w-5 h-5" aria-hidden="true" />
              Gửi hàng thành công! Đơn #{pendingDelivery.id} đang chờ nhận, mã OTP đã được phát hành cho người nhận.
            </div>
            <div className="flex flex-wrap gap-3">
              <button
                type="button"
                onClick={onGoToS9}
                className={`min-h-[44px] px-4 py-2.5 text-sm font-semibold inline-flex items-center gap-2 cursor-pointer ${t.primaryBtn}`}
              >
                <History className="w-4 h-4" aria-hidden="true" />
                Xem lịch sử đơn đã gửi (S9)
              </button>
              <button
                type="button"
                onClick={onGoToS7}
                className={`min-h-[44px] px-4 py-2.5 text-sm font-semibold cursor-pointer ${t.secondaryBtn}`}
              >
                Gửi đơn tiếp theo (S7)
              </button>
            </div>
          </div>
        )}

        {errMsg && <div className={`mt-3 p-3 rounded-xl border text-xs ${t.alertError}`}>{errMsg}</div>}
      </div>
    </div>
  );
}
