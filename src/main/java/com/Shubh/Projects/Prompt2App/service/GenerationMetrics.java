package com.Shubh.Projects.Prompt2App.service;

import com.Shubh.Projects.Prompt2App.entity.UsageLog;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Locale;

@Component
@RequiredArgsConstructor
public class GenerationMetrics {
    private final MeterRegistry registry;

    public enum Outcome { SUCCEEDED, REPAIRED, NO_EDITS, BUILD_FAILED, FAILED, CANCELLED }

    @PostConstruct
    void initializeMetrics() {
        // Register the bounded series at startup so Prometheus can scrape a zero baseline
        // before the first request, including outcomes and token kinds we have not seen yet.
        registry.counter("prompt2app.generation.started");
        registry.counter("prompt2app.generation.repairs");
        registry.timer("prompt2app.generation.first_text");
        for (Outcome outcome : Outcome.values()) {
            String status = outcome.name().toLowerCase(Locale.ROOT);
            registry.timer("prompt2app.generation.duration", "outcome", status);
            registry.summary("prompt2app.generation.model_calls", "outcome", status);
        }
        for (String attempt : new String[]{"initial", "repair"}) {
            for (String outcome : new String[]{"succeeded", "repairable_failure", "other_failure"}) {
                registry.counter("prompt2app.generation.build_attempts", "attempt", attempt, "outcome", outcome);
            }
        }
        for (UsageLog.Status status : UsageLog.Status.values()) {
            registry.counter("prompt2app.llm.calls", "status", status.name().toLowerCase(Locale.ROOT));
        }
        for (String kind : new String[]{"input", "output", "total", "cached_input", "cache_eligible_input", "cache_write"}) {
            registry.counter("prompt2app.llm.tokens", "kind", kind);
        }
        registry.counter("prompt2app.tool.file_reads", "result", "requested");
        registry.counter("prompt2app.tool.file_reads", "result", "missing");
        registry.counter("prompt2app.tool.read_batches", "result", "first");
        registry.counter("prompt2app.tool.read_batches", "result", "repeated");
    }

    // Spring AI already measures model and tool duration. Record the additional
    // application-level outcomes and usage needed to explain generation reliability.
    public Timer.Sample generationStarted() {
        registry.counter("prompt2app.generation.started").increment();
        return Timer.start(registry);
    }

    public void generationFinished(Timer.Sample sample, Outcome outcome, int modelCalls) {
        String status = outcome.name().toLowerCase(Locale.ROOT);
        // A Timer records both duration and count, so no separate completion counter is needed.
        sample.stop(registry.timer("prompt2app.generation.duration", "outcome", status));
        registry.summary("prompt2app.generation.model_calls", "outcome", status).record(modelCalls);
    }

    public void firstText(long millis) {
        registry.timer("prompt2app.generation.first_text").record(Duration.ofMillis(millis));
    }

    public void buildFinished(int repairAttempt, boolean successful, boolean repairable) {
        String outcome = successful ? "succeeded" : repairable ? "repairable_failure" : "other_failure";
        registry.counter("prompt2app.generation.build_attempts", "outcome", outcome,
                "attempt", repairAttempt == 0 ? "initial" : "repair").increment();
    }

    public void repairStarted() {
        registry.counter("prompt2app.generation.repairs").increment();
    }

    // Record one final provider snapshot per call. Unknown token counts remain unreported.
    // Cached input is already part of input, and the eligible denominator uses matching rows.
    public void modelCallFinished(UsageLog call) {
        registry.counter("prompt2app.llm.calls", "status", call.getStatus().name().toLowerCase(Locale.ROOT)).increment();
        tokens("input", call.getPromptTokens());
        tokens("output", call.getCompletionTokens());
        tokens("total", call.getTotalTokens());
        tokens("cache_write", call.getCacheWriteTokens());
        if (call.getCachedTokens() != null && call.getPromptTokens() != null) {
            tokens("cached_input", call.getCachedTokens());
            tokens("cache_eligible_input", call.getPromptTokens());
        }
    }

    private void tokens(String kind, Number value) {
        if (value != null && value.longValue() >= 0) {
            registry.counter("prompt2app.llm.tokens", "kind", kind).increment(value.longValue());
        }
    }

    public void fileReadStarted(int requested, boolean repeated) {
        registry.counter("prompt2app.tool.file_reads", "result", "requested").increment(requested);
        registry.counter("prompt2app.tool.read_batches", "result", repeated ? "repeated" : "first").increment();
    }

    public void fileReadMissing() {
        registry.counter("prompt2app.tool.file_reads", "result", "missing").increment();
    }
}
