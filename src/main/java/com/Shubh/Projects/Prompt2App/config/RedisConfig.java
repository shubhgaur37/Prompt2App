package com.Shubh.Projects.Prompt2App.config;

import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.stereotype.Component;

@Component
@RefreshScope // Reads the updated configuration after /actuator/refresh.
@Getter
public class RedisConfig {
    private final long inactivityTimeoutSeconds;

    public RedisConfig(@Value("${preview.inactivity-timeout-seconds:900}") long inactivityTimeoutSeconds) {
        if (inactivityTimeoutSeconds <= 0) throw new IllegalArgumentException("Preview timeout must be positive");
        this.inactivityTimeoutSeconds = inactivityTimeoutSeconds;
    }
}
