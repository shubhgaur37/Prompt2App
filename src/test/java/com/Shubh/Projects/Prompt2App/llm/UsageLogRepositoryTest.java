package com.Shubh.Projects.Prompt2App.llm;

import com.Shubh.Projects.Prompt2App.entity.ChatSession;
import com.Shubh.Projects.Prompt2App.entity.ChatSessionId;
import com.Shubh.Projects.Prompt2App.entity.UsageLog;
import com.Shubh.Projects.Prompt2App.repository.UsageLogRepository;
import org.hibernate.Session;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class UsageLogRepositoryTest {
    @Test
    void totalsAreScopedByUserProjectAndHalfOpenDay() {
        var config = new Configuration().addAnnotatedClass(ChatSession.class).addAnnotatedClass(UsageLog.class)
                .setProperty("hibernate.connection.url", "jdbc:h2:mem:usage;MODE=PostgreSQL")
                .setProperty("hibernate.hbm2ddl.auto", "create-drop");
        try (var factory = config.buildSessionFactory(); var session = factory.openSession()) {
            var repository = new JpaRepositoryFactory(session).getRepository(UsageLogRepository.class);
            var start = Instant.parse("2026-01-01T00:00:00Z");
            var end = start.plus(1, ChronoUnit.DAYS);
            session.beginTransaction();
            var first = chat(session, 1, 7);
            log(session, first, start, 100, 60L);
            log(session, first, start.plusSeconds(1), null, null);
            log(session, first, end, 400, 10L);
            log(session, chat(session, 2, 7), start, 200, null);
            log(session, chat(session, 1, 8), start, 500, 20L);
            var partial = chat(session, 1, 9);
            log(session, partial, start, 100, 60L);
            log(session, partial, start, 50, 0L);
            log(session, partial, start, 300, null);
            log(session, partial, start, null, 20L);
            log(session, chat(session, 1, 10), start, 0, 0L);
            session.getTransaction().commit();
            var totals = repository.totals(7L, 1L, start, end);
            assertEquals(2L, totals.getCalls());
            assertEquals(1L, totals.getReportedCalls());
            assertEquals(100L, totals.getTokensUsed());
            assertEquals(60L, totals.getCachedTokens());
            assertEquals(300L, repository.totals(7L, null, start, end).getTokensUsed());
            var mixed = repository.totals(9L, null, start, end);
            assertEquals(450L, mixed.getPromptTokens());
            assertEquals(80L, mixed.getCachedTokens());
            assertEquals(0.4, mixed.getCacheReadRatio(), 0.00001); // 60 / (100 + 50)
            assertNull(repository.totals(10L, null, start, end).getCacheReadRatio());
            var empty = repository.totals(11L, null, start, end);
            assertNull(empty.getCacheReadRatio());
            assertEquals(0L, empty.getTokensUsed());
            assertNull(empty.getCachedTokens());
        }
    }

    private ChatSession chat(Session session, long project, long user) {
        var chat = ChatSession.builder().chatSessionId(new ChatSessionId(project, user)).build();
        session.persist(chat);
        return chat;
    }

    private void log(Session session, ChatSession chat, Instant time, Integer tokens, Long cached) {
        session.persist(UsageLog.builder().chatSession(chat).generationId(UUID.randomUUID())
                .invocationOrder(1).promptTokens(tokens).totalTokens(tokens).cachedTokens(cached).createdAt(time)
                .status(UsageLog.Status.COMPLETED).build());
    }
}
