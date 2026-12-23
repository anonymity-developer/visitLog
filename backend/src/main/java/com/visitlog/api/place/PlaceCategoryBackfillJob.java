package com.visitlog.api.place;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Runs the category backfill on the worker only, a few places at a time. */
@Component
@ConditionalOnProperty(name = "visitlog.analysis.worker.enabled", havingValue = "true")
class PlaceCategoryBackfillJob {
    private final PlaceCategoryBackfill backfill;

    PlaceCategoryBackfillJob(PlaceCategoryBackfill backfill) {
        this.backfill = backfill;
    }

    @Scheduled(initialDelayString = "PT30S", fixedDelayString = "PT1M")
    void run() {
        backfill.fillBatch(10);
    }
}
