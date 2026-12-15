package com.Shubh.Projects.Prompt2App.repository;

import com.Shubh.Projects.Prompt2App.entity.ChatSession;
import com.Shubh.Projects.Prompt2App.entity.ChatSessionId;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ChatSessionRepository extends JpaRepository<ChatSession, ChatSessionId> {
}
