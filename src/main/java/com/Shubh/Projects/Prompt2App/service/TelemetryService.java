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

    public Mono<Void> record(UsageLog usage) {
        // JPA blocks. Complete the write off the streaming thread without retrying a paid model call.
        return Mono.fromRunnable(() -> usageLogRepository.save(usage))
                .subscribeOn(Schedulers.boundedElastic())
                .doOnError(error -> log.error("Usage write failed | generation={} call={}",
                        usage.getGenerationId(), usage.getInvocationOrder(), error))
                .onErrorComplete()
                .then();
    }

    public UsageLogRepository.Totals today(Long userId, Long projectId) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        return usageLogRepository.totals(userId, projectId, today.atStartOfDay().toInstant(ZoneOffset.UTC),
                today.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC));
    }
}
