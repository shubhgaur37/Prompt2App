package com.Shubh.Projects.Prompt2App.service;

import com.Shubh.Projects.Prompt2App.entity.UsageLog;
import com.Shubh.Projects.Prompt2App.repository.UsageLogRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.LocalDate;
import java.time.ZoneOffset;

@Service
@RequiredArgsConstructor
@Slf4j
public class TelemetryService {
    private final UsageLogRepository usageLogRepository;

    public Mono<Void> record(UsageLog usageLog) {
        // JPA blocks. Complete the write off the streaming thread without retrying a paid model call.
        return Mono.fromRunnable(() -> usageLogRepository.save(usageLog))
                .subscribeOn(Schedulers.boundedElastic())
                .doOnError(error -> log.error("Usage write failed | generation={} call={}",
                        usageLog.getGenerationId(), usageLog.getInvocationOrder(), error))
                .onErrorComplete() // Convert the logged telemetry error into completion so generation continues.
                .then(); // Wait for the operation and expose only its completion as Mono<Void>.
    }

    public UsageLogRepository.Totals today(Long userId, Long projectId) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        return usageLogRepository.totals(userId, projectId, today.atStartOfDay().toInstant(ZoneOffset.UTC),
                today.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC));
    }
}
