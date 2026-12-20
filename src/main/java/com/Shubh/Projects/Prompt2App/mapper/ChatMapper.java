package com.Shubh.Projects.Prompt2App.mapper;

import com.Shubh.Projects.Prompt2App.entity.ChatMessage;
import org.mapstruct.Mapper;
import org.springframework.ai.chat.model.ChatResponse;

import java.util.List;

@Mapper(componentModel = "spring")
public interface ChatMapper {
    List<ChatResponse> toListOfChatResponse(List<ChatMessage> chatMessageList);
}
