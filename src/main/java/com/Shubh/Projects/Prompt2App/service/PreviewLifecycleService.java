package com.Shubh.Projects.Prompt2App.service;

import com.Shubh.Projects.Prompt2App.config.RedisConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.Limit;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Map;

@Service
@Slf4j
public class PreviewLifecycleService {
    static final String INACTIVITY_TIMEOUT_KEY = "preview:inactivity-timeout-seconds";
    private static final String REVERSE_PROXY_PORT = "8090";
    private final StringRedisTemplate stringRedisTemplate;
    private final String previewDomain;
    private final RedisConfig redisConfig;

    // The refreshable config supplies the current timeout when a preview is registered.
    public PreviewLifecycleService(StringRedisTemplate stringRedisTemplate,
                                   @Value("${preview.domain}") String previewDomain,
                                   RedisConfig redisConfig) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.previewDomain = previewDomain;
        this.redisConfig = redisConfig;
    }

    public String projectDomain(Long projectId) {
        return "project-" + projectId + "." + previewDomain;
    }

    // Deployment and the status API return the same public preview address.
    public String previewUrl(Long projectId) {
        return "http://" + projectDomain(projectId) + ":" + REVERSE_PROXY_PORT;
    }

    public String routeKey(Long projectId) {
        return "route:" + projectDomain(projectId);
    }

    // for frontend
    private String eventStream(Long projectId) {
        return "stream:preview:events:" + projectId;
    }

    public void registerRoute(Long projectId, String target) {
        // Read the latest timeout and update the shared Redis key on each successful deployment.
        Duration inactivityTimeout = Duration.ofSeconds(redisConfig.getInactivityTimeoutSeconds());
        stringRedisTemplate.opsForValue().set(INACTIVITY_TIMEOUT_KEY, String.valueOf(inactivityTimeout.toSeconds()));
        stringRedisTemplate.opsForValue().set(routeKey(projectId), target, inactivityTimeout);
        log.info("Preview route registered | projectId={} ttlSeconds={}", projectId, inactivityTimeout.toSeconds());
        publish(projectId, "PREVIEW_READY", "");
    }

    public String getRoute(Long projectId) {
        return stringRedisTemplate.opsForValue().get(routeKey(projectId));
    }

    public void removeRoute(Long projectId) {
        stringRedisTemplate.delete(routeKey(projectId));
    }

    public void previewExpired(Long projectId, String reason) {
        publish(projectId, "PREVIEW_EXPIRED", reason);
    }

    private void publish(Long projectId, String type, String reason) {
        // A per-project stream lets every viewer read the latest event without consuming it for others.
        String stream = eventStream(projectId);
        var eventId = stringRedisTemplate.opsForStream().add(MapRecord.create(stream, Map.of("type", type, "reason", reason)));
        log.info("Preview stream event published | projectId={} type={} reason={} eventId={}", projectId, type, reason, eventId);
        stringRedisTemplate.opsForStream().trim(stream, 100);
        stringRedisTemplate.expire(stream, Duration.ofDays(7));
    }

    public record PreviewStatus(boolean active, String expiredReason, String previewUrl) {}

    @PreAuthorize("@security.canViewProject(#projectId)")
    public PreviewStatus getStatus(Long projectId) {
        // Authorized viewers can discover an existing preview without deploying it.
        if (getRoute(projectId) != null) return new PreviewStatus(true, null, previewUrl(projectId));
        var events = stringRedisTemplate.opsForStream().reverseRange(eventStream(projectId), Range.unbounded(), Limit.limit().count(1));
        // A new deployment may already have registered a route after the previous expiry event.
        if (getRoute(projectId) != null) return new PreviewStatus(true, null, previewUrl(projectId));
        if (events != null && !events.isEmpty() && "PREVIEW_EXPIRED".equals(events.getFirst().getValue().get("type"))) {
            return new PreviewStatus(false, String.valueOf(events.getFirst().getValue().get("reason")), null);
        }
        return new PreviewStatus(false, null, null);
    }
}
