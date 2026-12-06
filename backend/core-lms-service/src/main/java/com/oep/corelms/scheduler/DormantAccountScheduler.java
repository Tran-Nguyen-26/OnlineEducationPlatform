package com.oep.corelms.scheduler;

import com.oep.corelms.repository.RefreshTokenRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.corelms.repository.VideoHeartbeatLogRepository;
import com.oep.corelms.security.TokenRevocationService;
import com.oep.corelms.service.AuditLogService;
import com.oep.corelms.service.EventNotifier;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.enums.AccountStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;

/**
 * Dormant Policy (DR-03 / Decree 356/2025): transitions non-root ACTIVE accounts with >= 24 months of inactivity
 * to DORMANT, revokes active sessions, purges video Heartbeat telemetry logs, and preserves academic records.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DormantAccountScheduler {

    private final UserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final TokenRevocationService tokenRevocation;
    private final VideoHeartbeatLogRepository heartbeatLogs;
    private final AuditLogService audit;
    private final EventNotifier notifier;

    @Value("${oep.privacy.dormant-months:24}")
    private int dormantMonths;

    @Scheduled(cron = "${oep.privacy.dormant-cron:0 30 3 * * *}")
    @SchedulerLock(name = "dormantAccountSweep", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    @Transactional
    public void sweep() {
        Instant now = Instant.now();
        Instant cutoff = ZonedDateTime.ofInstant(now, ZoneOffset.UTC).minusMonths(dormantMonths).toInstant();
        List<User> candidates = users.findDormantCandidates(cutoff);
        if (candidates.isEmpty()) {
            return;
        }

        int transitioned = 0;
        for (User u : candidates) {
            if (u.isRootAdmin() || u.getAccountStatus() != AccountStatus.ACTIVE) {
                continue;
            }
            u.setAccountStatus(AccountStatus.DORMANT);
            u.setDormantAt(now);
            users.save(u);

            refreshTokens.findByUser_IdAndRevokedFalse(u.getId()).forEach(rt -> {
                rt.setRevoked(true);
                tokenRevocation.revokeJti(rt.getAccessJti());
            });
            refreshTokens.revokeAllForUser(u.getId());
            tokenRevocation.revokeAllAccessTokens(u.getId());

            int purgedHeartbeats = heartbeatLogs.deleteAllByUserId(u.getId());
            audit.record(u.getId(), "ACCOUNT_MARKED_DORMANT", "USER", u.getId(),
                    Map.of("monthsInactive", dormantMonths, "purgedHeartbeatLogs", purgedHeartbeats));
            notifier.sendEmailDirect(
                    u.getId(),
                    "ACCOUNT_DORMANT",
                    "Tài khoản OEP đã chuyển sang trạng thái ngủ đông",
                    "Tài khoản của bạn không đăng nhập trong " + dormantMonths
                            + " tháng qua nên đã chuyển sang trạng thái ngủ đông và nhật ký xem video đã được xóa theo Nghị định 356/2025/NĐ-CP. "
                            + "Bạn có thể kích hoạt lại tài khoản bất kỳ lúc nào qua OTP email.",
                    "dormant:" + u.getId() + ":" + now.getEpochSecond());
            transitioned++;
        }
        log.info("Dormant sweep transitioned {} inactive account(s) (>= {} months) to DORMANT", transitioned, dormantMonths);
    }
}
