package com.smartlocker.audit;

import com.smartlocker.auth.User;
import com.smartlocker.auth.UserRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Dịch vụ ghi và đọc nhật ký thao tác an toàn trong bảng audit_events.
 */
@Service
public class AuditService {

    private static final int MAX_DETAIL_LENGTH = 500;
    private static final int MAX_LIMIT = 2000;

    private final AuditEventRepository auditEventRepository;
    private final UserRepository userRepository;

    public AuditService(AuditEventRepository auditEventRepository, UserRepository userRepository) {
        this.auditEventRepository = auditEventRepository;
        this.userRepository = userRepository;
    }

    public void record(Long actorId, String action, String detail) {
        AuditEvent event = new AuditEvent();
        event.setActorId(actorId);
        event.setAction(action);
        // Cột detail tối đa 500 ký tự: cắt bớt để việc ghi nhật ký không bao giờ làm hỏng thao tác chính
        event.setDetail(detail != null && detail.length() > MAX_DETAIL_LENGTH
                ? detail.substring(0, MAX_DETAIL_LENGTH) : detail);
        auditEventRepository.save(event);
    }

    /** PRD: người dùng đã đăng nhập gọi chức năng không đúng quyền thì từ chối và ghi nhật ký. */
    public void recordDenied(String method, String path) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof User actor) {
            record(actor.getId(), "ACCESS_DENIED", "Bị từ chối do sai quyền: " + method + " " + path);
        }
    }

    /** Lấy các bản ghi mới nhất (có giới hạn để trang nhật ký không chậm dần theo thời gian). */
    @Transactional(readOnly = true)
    public List<AuditLogView> latest(int limit) {
        int size = Math.max(1, Math.min(limit, MAX_LIMIT));
        List<AuditEvent> events = auditEventRepository.findAllByOrderByCreatedAtDescIdDesc(PageRequest.of(0, size));

        List<Long> actorIds = events.stream().map(AuditEvent::getActorId).filter(Objects::nonNull).distinct().toList();
        Map<Long, String> usernames = userRepository.findAllById(actorIds).stream()
                .collect(Collectors.toMap(User::getId, User::getUsername));

        return events.stream()
                .map(e -> new AuditLogView(e.getId(), e.getActorId(), usernames.get(e.getActorId()),
                        e.getAction(), e.getDetail(), e.getCreatedAt()))
                .toList();
    }

    public record AuditLogView(
            Long id, Long actorId, String actorUsername, String action, String detail, Instant createdAt
    ) {
    }
}
