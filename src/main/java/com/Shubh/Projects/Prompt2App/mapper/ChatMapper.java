package com.Shubh.Projects.Prompt2App.mapper;

import com.Shubh.Projects.Prompt2App.entity.ChatMessage;
import org.mapstruct.Mapper;
import com.Shubh.Projects.Prompt2App.dto.chat.ChatResponse;

import java.util.List;

@Mapper(componentModel = "spring")
public interface ChatMapper {
    List<ChatResponse> toListOfChatResponse(List<ChatMessage> chatMessageList);
}
