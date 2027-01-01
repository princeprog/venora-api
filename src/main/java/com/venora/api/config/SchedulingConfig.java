package com.venora.api.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Runs the scheduled jobs. Tests turn them off ({@code venora.jobs.enabled=false}) and call the jobs directly. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnBooleanProperty(name = "venora.jobs.enabled", matchIfMissing = true)
class SchedulingConfig {

}
