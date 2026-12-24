package com.securepay.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Turns the timers on. Off with securepay.scheduler.enabled=false (the tests do, and call the jobs directly). */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "securepay.scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {
}
