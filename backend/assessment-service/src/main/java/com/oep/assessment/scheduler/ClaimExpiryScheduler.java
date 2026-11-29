package com.oep.assessment.scheduler;

import com.oep.assessment.repository.AssignmentSubmissionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/** Releases expired 30-minute grading claim leases back to SUBMITTED or PENDING_REGRADE. */
@Component
@RequiredArgsConstructor
@Slf4j
public class ClaimExpiryScheduler {

    private final AssignmentSubmissionRepository submissions;

    @Scheduled(fixedDelay = 60000)
    @SchedulerLock(name = "claimExpirySweep", lockAtMostFor = "PT2M", lockAtLeastFor = "PT0S")
    @Transactional
    public void sweep() {
        int released = submissions.releaseExpiredClaims(Instant.now());
        if (released > 0) {
            log.info("Released {} expired submission claim(s)", released);
        }
    }
}
