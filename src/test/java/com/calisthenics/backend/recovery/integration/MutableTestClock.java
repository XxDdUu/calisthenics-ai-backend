package com.calisthenics.backend.recovery.integration;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Mutable UTC Clock for deterministic multi-day recovery & monitoring integration tests.
 */
public class MutableTestClock extends Clock {

    private final AtomicReference<Instant> currentInstant;
    private final ZoneId zone;

    public MutableTestClock(Instant initialInstant) {
        this(initialInstant, ZoneOffset.UTC);
    }

    private MutableTestClock(Instant initialInstant, ZoneId zone) {
        this.currentInstant = new AtomicReference<>(initialInstant);
        this.zone = zone;
    }

    public void setDate(LocalDate date) {
        this.currentInstant.set(date.atTime(10, 0).toInstant(ZoneOffset.UTC));
    }

    public void plusDays(long days) {
        this.currentInstant.updateAndGet(i -> i.plusSeconds(days * 86_400L));
    }

    public LocalDate currentDate() {
        return LocalDate.ofInstant(currentInstant.get(), zone);
    }

    @Override
    public ZoneId getZone() {
        return zone;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return new MutableTestClock(currentInstant.get(), zone);
    }

    @Override
    public Instant instant() {
        return currentInstant.get();
    }
}
