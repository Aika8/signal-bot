package io.github.signalbot.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Autonomous paper-trading mode (D-011). One switch that ties together the triggers, the Claude decision engine and
 * the AUTO paper execution so the service runs the full loop unattended, instead of leaving autonomy to be assembled
 * by hand from three unrelated flags (a half-on state silently stops trading).
 *
 * <p>{@code enabled} is the single authoritative switch. When it is on, {@link io.github.signalbot.autonomous.AutonomousMode}
 * fails startup unless the three sub-flags agree ({@code claude.enabled=true}, {@code trigger.dry-run=false},
 * {@code execution.mode=AUTO}). It never turns real orders on: there is no order-placing port, and every fill books
 * only the paper wallet (README, {@code NoOrderPortTest}).
 *
 * @param enabled         the single switch for autonomous paper trading; default off
 * @param trackRecordCron Spring cron for the liveness/track-record heartbeat (Almaty); used via the
 *                        {@code @Scheduled} placeholder, bound here so it is documented and validated
 */
@ConfigurationProperties(prefix = "signalbot.autonomous")
public record AutonomousProperties(boolean enabled, String trackRecordCron) {
}
