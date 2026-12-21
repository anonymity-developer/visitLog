package com.visitlog.api.analysis;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.visitlog.api.analysis.AnalysisJobs.Claim;

@Component
@ConditionalOnProperty(name = "visitlog.analysis.worker.enabled", havingValue = "true")
public class AnalysisWorker {
    private static final Logger log = LoggerFactory.getLogger(AnalysisWorker.class);
    private final AnalysisJobs jobs;
    private final AnalysisProcessor processor;
    private final Duration claimDelay;

    public AnalysisWorker(AnalysisJobs jobs, AnalysisProcessor processor,
                          @Value("${visitlog.analysis.claim-delay:PT0S}") Duration claimDelay) {
        this.jobs = jobs;
        this.processor = processor;
        this.claimDelay = claimDelay;
    }

    @Scheduled(fixedDelayString = "${visitlog.analysis.poll-interval:PT1S}")
    public void poll() {
        jobs.claim().ifPresent(this::run);
    }

    private void run(Claim claim) {
        try {
            if (!claimDelay.isZero()) {
                Thread.sleep(claimDelay);
            }
            processor.process(claim);
        } catch (InterruptedException stopped) {
            // Stop promptly. Another worker may acquire the job after its lease expires.
            Thread.currentThread().interrupt();
        } catch (RuntimeException failure) {
            log.warn("Analysis attempt failed for job {} ({}).", claim.id(), failure.getClass().getSimpleName());
            jobs.fail(claim);
        }
    }
}
