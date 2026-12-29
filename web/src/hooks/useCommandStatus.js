import { useEffect, useRef, useState } from 'react';
import { commandApi } from '../api/client';

/**
 * Theo dõi lệnh mở ngăn mỗi giây: PENDING_OPEN -> OPENED -> CLOSED, hoặc TIMED_OUT / FAULT.
 * Vẫn theo dõi tiếp sau TIMED_OUT và FAULT vì tủ có thể phản hồi muộn hoặc cửa được đóng lại sau đó.
 * onChange(command) chỉ được gọi khi trạng thái thật sự thay đổi.
 */
export function useCommandStatus(correlationId, onChange) {
  // Lưu kèm mã lệnh để khi đổi sang lệnh khác không dùng nhầm trạng thái của lệnh cũ
  const [state, setState] = useState({ id: null, status: null });
  const onChangeRef = useRef(onChange);

  useEffect(() => {
    onChangeRef.current = onChange;
  });

  useEffect(() => {
    if (!correlationId) return undefined;
    let last = 'PENDING_OPEN';
    let stopped = false;
    let timer = null;

    const poll = async () => {
      try {
        const command = await commandApi.getStatus(correlationId);
        if (stopped) return;
        if (command.status !== last) {
          last = command.status;
          setState({ id: correlationId, status: last });
          onChangeRef.current?.(command);
        }
      } catch {
        // Mạng chập chờn: giữ nguyên trạng thái, lần sau hỏi lại
      }
      // Hỏi xong mới hẹn lần kế tiếp để không dồn nhiều yêu cầu khi máy chủ chậm
      if (!stopped && last !== 'CLOSED') timer = setTimeout(poll, 1000);
    };

    timer = setTimeout(poll, 500);
    return () => {
      stopped = true;
      clearTimeout(timer);
    };
  }, [correlationId]);

  if (!correlationId) return null;
  return state.id === correlationId ? state.status : 'PENDING_OPEN';
}
