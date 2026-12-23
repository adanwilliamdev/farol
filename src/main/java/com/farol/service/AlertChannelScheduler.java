package com.farol.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "uptime.scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class AlertChannelScheduler {

    private final AlertChannelService channels;

    public AlertChannelScheduler(AlertChannelService channels) {
        this.channels = channels;
    }

    @Scheduled(initialDelayString = "PT10S", fixedDelayString = "PT10S")
    public void run() {
        channels.dispatch();
    }
}
