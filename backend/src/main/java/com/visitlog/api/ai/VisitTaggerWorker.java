package com.visitlog.api.ai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Polls the keyword classification queue in the process that runs the analysis worker. */
@Component
@ConditionalOnProperty(name = "visitlog.analysis.worker.enabled", havingValue = "true")
class VisitTaggerWorker {

    private static final Logger log = LoggerFactory.getLogger(VisitTaggerWorker.class);

    private final VisitTagging tagging;

    VisitTaggerWorker(VisitTagging tagging) {
        this.tagging = tagging;
    }

    @Scheduled(fixedDelayString = "${visitlog.ai.poll-interval:PT5S}")
    void poll() {
        try {
            tagging.runOnce();
        } catch (RuntimeException e) {
            log.warn("Keyword classification tick failed ({})", e.getClass().getSimpleName());
        }
    }
}
