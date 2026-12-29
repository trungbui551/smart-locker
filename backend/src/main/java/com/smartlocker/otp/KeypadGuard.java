package com.smartlocker.otp;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Chống dò mã trên bàn phím của tủ. Bàn phím không biết ai đang bấm nên không khóa được từng đơn,
 * thay vào đó khóa tạm cả bàn phím: sai 3 lần khóa 60 giây, tái phạm thì 120, 240... tối đa 900 giây.
 * Người nhận vẫn mở được bằng Web/App trong lúc bàn phím bị khóa.
 */
@Component
public class KeypadGuard {

    private static final long MAX_LOCK_SECONDS = 900;

    private final int maxFailedAttempts;
    private final long baseLockSeconds;
    private final Map<String, State> states = new ConcurrentHashMap<>();

    // failures: số lần sai liên tiếp; lockRounds: số lần bàn phím đã bị khóa liên tiếp
    private record State(int failures, int lockRounds, Instant lockedUntil, Instant lastFailureAt) {
    }

    public KeypadGuard(
            @Value("${app.otp.keypad-max-failed-attempts:3}") int maxFailedAttempts,
            @Value("${app.otp.keypad-lock-seconds:60}") long baseLockSeconds
    ) {
        this.maxFailedAttempts = maxFailedAttempts;
        this.baseLockSeconds = baseLockSeconds;
    }

    /** Số giây còn bị khóa, 0 nếu bàn phím đang dùng được. */
    public long remainingLockSeconds(String lockerId) {
        State state = states.get(lockerId);
        if (state == null || state.lockedUntil() == null) {
            return 0;
        }
        long millis = Duration.between(Instant.now(), state.lockedUntil()).toMillis();
        return millis <= 0 ? 0 : (millis + 999) / 1000;
    }

    /** Ghi nhận một lần nhập sai. Trả về số giây bị khóa, 0 nếu chưa tới mức khóa. */
    public long recordFailure(String lockerId) {
        State next = states.compute(lockerId, (id, old) -> {
            Instant now = Instant.now();
            // Không ai nhập sai trong thời gian dài -> tính lại từ đầu
            boolean fresh = old == null || old.lastFailureAt().plusSeconds(2 * MAX_LOCK_SECONDS).isBefore(now);
            int failures = (fresh ? 0 : old.failures()) + 1;
            int rounds = fresh ? 0 : old.lockRounds();
            if (failures < maxFailedAttempts) {
                return new State(failures, rounds, null, now);
            }
            long seconds = Math.min(MAX_LOCK_SECONDS, baseLockSeconds * (1L << Math.min(rounds, 10)));
            return new State(0, rounds + 1, now.plusSeconds(seconds), now);
        });
        return next.lockedUntil() == null ? 0 : remainingLockSeconds(lockerId);
    }

    public void reset(String lockerId) {
        states.remove(lockerId);
    }
}
