package com.inspection.agent.repository;

import com.inspection.agent.entity.ChatMessage;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {
    List<ChatMessage> findBySessionIdOrderByCreatedAtAsc(String sessionId);
    List<ChatMessage> findTop200ByOrderByCreatedAtDesc();
    void deleteBySessionId(String sessionId);
}
