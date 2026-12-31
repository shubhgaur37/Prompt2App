package com.Shubh.Projects.Prompt2App.llm.advisors;

import com.Shubh.Projects.Prompt2App.entity.ChatSession;
import com.Shubh.Projects.Prompt2App.entity.UsageLog;
import com.Shubh.Projects.Prompt2App.service.TelemetryService;
import com.Shubh.Projects.Prompt2App.service.GenerationMetrics;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.metadata.EmptyUsage;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

// One advisor per generation attempt. Tool rounds and later repairs share the generation ID and counter.
@RequiredArgsConstructor
public class TelemetryAdvisor implements StreamAdvisor {
    private final TelemetryService telemetryService;
    private final ChatSession chatSession;
    private final String traceId;
    private final UUID generationId;
    private final AtomicInteger invocationOrder;
    private final GenerationMetrics metrics;

    private MessageTokens totalTokens;

    public record MessageTokens(Integer input, Integer output) {}

    // AIGenerationServiceImpl reads this snapshot on its background chat-save worker.
    // completed() already added this attempt's rounds, so finalizeChat needs no SUM query.
    // A new repair advisor starts with fresh totals for its own messages.
    public synchronized MessageTokens messageTokens() {
        return totalTokens == null ? new MessageTokens(null, null) : totalTokens;
    }

    @Override
    public int getOrder() {
        // Inside the tool loop we see individual calls before Spring AI accumulates usage.
        return ToolCallingAdvisor.DEFAULT_ORDER + 1;
    }

    @Override
    public String getName() {
        return "TelemetryAdvisor";
    }

    @Override
    public Flux<ChatClientResponse> adviseStream(ChatClientRequest request, StreamAdvisorChain chain) {
        // doOnComplete(() -> telemetryService.record(usage)) would discard the lazy Mono without
        // subscribing. usingWhen subscribes to one cleanup publisher and waits for it before
        // forwarding completion or error. Cancellation triggers cleanup without a downstream signal.
        return Flux.usingWhen(
                // 1. resourceSupplier: create one builder when this model round is subscribed to.
                Mono.fromSupplier(() -> UsageLog.builder().chatSession(chatSession).generationId(generationId)
                        .traceId(traceId).invocationOrder(invocationOrder.incrementAndGet()).createdAt(Instant.now())),
                // 2. resourceClosure: start the model stream and observe each chunk as it arrives.
                usageLogBuilder -> chain.nextStream(request).doOnNext(chunk -> capture(usageLogBuilder, chunk)),
                // 3. asyncComplete: on normal completion, add this round to the totals and save it.
                usageLogBuilder -> completed(usageLogBuilder.status(UsageLog.Status.COMPLETED).build()),
                // 4. asyncError: on stream failure, save any usage received before the error.
                (usageLogBuilder, error) -> record(usageLogBuilder.status(UsageLog.Status.FAILED).build()),
                // 5. asyncCancel: e.g. the SSE client disconnects and cancellation reaches this round.
                usageLogBuilder -> record(usageLogBuilder.status(UsageLog.Status.CANCELLED).build()));
    }

    // Both synchronized methods lock this attempt's advisor. The read-modify-write is atomic
    // and messageTokens() sees the update across threads. Other advisors have their own locks.
    // The lock is released when this method returns the Mono, before the asynchronous JPA write.
    private synchronized Mono<Void> completed(UsageLog usageLogPerCall) {
        // Count the final snapshot once per tool round, before the outer stream finishes.
        if (totalTokens == null) {
            totalTokens = new MessageTokens(usageLogPerCall.getPromptTokens(), usageLogPerCall.getCompletionTokens());
        } else {
            totalTokens = new MessageTokens(add(totalTokens.input(), usageLogPerCall.getPromptTokens()),
                    add(totalTokens.output(), usageLogPerCall.getCompletionTokens()));
        }
        return record(usageLogPerCall);
    }

    private Mono<Void> record(UsageLog call) {
        // Both the metrics and database receive the same final per-call usage snapshot.
        metrics.modelCallFinished(call);
        return telemetryService.record(call);
    }

    private Integer add(Integer previous, Integer current) {
        return previous == null || current == null ? null : previous + current;
    }

    private void capture(UsageLog.UsageLogBuilder usageLogBuilder, ChatClientResponse chunk) {
        // The same builder collects metadata from many chunks of a single model response.
        if (chunk.chatResponse() == null) return;
        var metadata = chunk.chatResponse().getMetadata();
        if (metadata.getModel() != null && !metadata.getModel().isBlank()) usageLogBuilder.model(metadata.getModel());
        if (metadata.getId() != null && !metadata.getId().isBlank()) usageLogBuilder.responseId(metadata.getId());

        // With the OpenAI Responses API, Spring AI attaches the usage totals to the final chunk
        // of each model call. Other providers may report usage in intermediate chunks too.
        // Skip chunks without usage so they cannot overwrite a previously received value.
        var usage = metadata.getUsage();
        if (usage == null || usage instanceof EmptyUsage) return;

        // Keep the latest usage snapshot for this call. If snapshots report 100, 200 and 300
        // tokens, the total is 300. Summing them would count the same tokens multiple times.
        usageLogBuilder.promptTokens(usage.getPromptTokens()).completionTokens(usage.getCompletionTokens())
                .totalTokens(usage.getTotalTokens()).cachedTokens(usage.getCacheReadInputTokens())
                .cacheWriteTokens(usage.getCacheWriteInputTokens());
    }
}
