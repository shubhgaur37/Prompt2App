package com.Shubh.Projects.Prompt2App.config.AI;


import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.SimpleLoggerAdvisor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ChatConfig {
    @Bean
    ChatClient chatClient(ChatClient.Builder builder) {
        return builder.
                defaultAdvisors(new SimpleLoggerAdvisor())
                .build();
    }

}
