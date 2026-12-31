package com.Shubh.Projects.Prompt2App.service;

import com.Shubh.Projects.Prompt2App.config.RedisConfig;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.context.scope.refresh.RefreshScope;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.Limit;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PreviewLifecycleServiceTest {
    private static final String ROUTE = "route:project-3.localhost";
    private static final String STREAM = "stream:preview:events:3";
    private final StringRedisTemplate stringRedisTemplate = mock(StringRedisTemplate.class, RETURNS_DEEP_STUBS);
    @SuppressWarnings("unchecked")
    private final StreamOperations<String, Object, Object> streamOperations = mock(StreamOperations.class);
    private final PreviewLifecycleService service = new PreviewLifecycleService(stringRedisTemplate, "localhost", new RedisConfig(120));

    @Test
    void storesConfiguredTimeoutForProxyRenewals() {
        when(stringRedisTemplate.opsForStream()).thenReturn(streamOperations);
        service.registerRoute(3L, "10.244.0.7:5173");
        service.registerRoute(4L, "10.244.0.8:5173");

        verify(stringRedisTemplate.opsForValue()).set(ROUTE, "10.244.0.7:5173", Duration.ofSeconds(120));
        verify(stringRedisTemplate.opsForValue()).set("route:project-4.localhost", "10.244.0.8:5173", Duration.ofSeconds(120));
        verify(stringRedisTemplate.opsForValue(), times(2)).set(PreviewLifecycleService.INACTIVITY_TIMEOUT_KEY, "120");
        service.removeRoute(3L);
        verify(stringRedisTemplate).delete(ROUTE);
        verify(stringRedisTemplate, never()).delete(PreviewLifecycleService.INACTIVITY_TIMEOUT_KEY);
    }

    @Test
    void refreshUpdatesTheSharedTimeoutOnNextDeployment() {
        var properties = new HashMap<String, Object>();
        properties.put("preview.inactivity-timeout-seconds", 120);
        when(stringRedisTemplate.opsForStream()).thenReturn(streamOperations);

        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("preview-test", properties));
            context.register(RefreshScope.class, RedisConfig.class);
            context.refresh();
            var lifecycle = new PreviewLifecycleService(stringRedisTemplate, "localhost", context.getBean(RedisConfig.class));
            lifecycle.registerRoute(3L, "10.244.0.7:5173");

            properties.put("preview.inactivity-timeout-seconds", 30);
            context.getBean(RefreshScope.class).refreshAll();
            lifecycle.registerRoute(4L, "10.244.0.8:5173");

            verify(stringRedisTemplate.opsForValue()).set(PreviewLifecycleService.INACTIVITY_TIMEOUT_KEY, "120");
            verify(stringRedisTemplate.opsForValue()).set(PreviewLifecycleService.INACTIVITY_TIMEOUT_KEY, "30");
            verify(stringRedisTemplate.opsForValue()).set(ROUTE, "10.244.0.7:5173", Duration.ofSeconds(120));
            verify(stringRedisTemplate.opsForValue()).set("route:project-4.localhost", "10.244.0.8:5173", Duration.ofSeconds(30));
        }
    }

    @Test
    void exposesExpiryEventAndIgnoresItOncePreviewIsRedeployed() {
        when(stringRedisTemplate.opsForStream()).thenReturn(streamOperations);
        service.previewExpired(3L, "INACTIVITY");
        verify(streamOperations).add(MapRecord.create(STREAM, Map.of("type", "PREVIEW_EXPIRED", "reason", "INACTIVITY")));

        var expiredEvent = MapRecord.create(STREAM, Map.<Object, Object>of("type", "PREVIEW_EXPIRED", "reason", "INACTIVITY"));
        when(streamOperations.reverseRange(eq(STREAM), any(Range.class), any(Limit.class))).thenReturn(List.of(expiredEvent));
        assertEquals(new PreviewLifecycleService.PreviewStatus(false, "INACTIVITY", null), service.getStatus(3L));

        when(stringRedisTemplate.opsForValue().get(ROUTE)).thenReturn("10.244.0.8:5173");
        assertEquals(new PreviewLifecycleService.PreviewStatus(true, null, "http://project-3.localhost:8090"), service.getStatus(3L));
    }
}
