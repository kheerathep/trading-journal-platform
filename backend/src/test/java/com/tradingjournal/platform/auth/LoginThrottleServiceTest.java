package com.tradingjournal.platform.auth;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LoginThrottleServiceTest {

    @Test
    void throttleBoundsTrackedKeysAtMaxCapacity() {
        LoginThrottleService throttle = new LoginThrottleService();

        for (int i = 0; i < LoginThrottleService.MAX_TRACKED_KEYS + 250; i++) {
            throttle.recordFailure("attacker" + i + "@example.com|127.0.0.1");
        }

        assertThat(throttle.trackedKeyCount()).isLessThanOrEqualTo(LoginThrottleService.MAX_TRACKED_KEYS);
    }
}
