package com.Shubh.Projects.Prompt2App.repository;

import com.Shubh.Projects.Prompt2App.entity.ChatMessage;
import com.Shubh.Projects.Prompt2App.entity.ChatSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface ChatMessageRepository extends JpaRepository<ChatMessage,Long> {

    // With lazy loading, mapping N messages can trigger 1 message query plus N event queries.
    // @Transactional or Open Session in View can keep the session open for those reads,
    // but neither prevents N+1. After the session closes, accessing an uninitialized
    // collection can throw LazyInitializationException.
    //
    // LEFT JOIN FETCH loads this session's messages and events in one query, including
    // messages with no events. The mapper can then read chatEvents without @Transactional.
    //
    // JPQL orders messages chronologically, with the ID breaking timestamp ties.
    // sequenceOrder restarts for each message. @OrderBy on ChatMessage.chatEvents
    // sorts each list on load, so we can omit sequenceOrder from this query.
    // Adding events to an in-memory list does not automatically sort it.
    @Query("""
            SELECT m FROM ChatMessage m
            LEFT JOIN FETCH m.chatEvents
            WHERE m.chatSession = :chatSession
            ORDER BY m.createdAt ASC, m.id ASC
            """)
    List<ChatMessage> findByChatSession(ChatSession chatSession);
}
