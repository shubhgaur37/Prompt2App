package com.Shubh.Projects.Prompt2App.llm;

import com.Shubh.Projects.Prompt2App.entity.ChatEvent;
import com.Shubh.Projects.Prompt2App.enums.ChatEventType;
import com.knuddels.jtokkit.Encodings;
import com.knuddels.jtokkit.api.Encoding;
import com.knuddels.jtokkit.api.EncodingType;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class LLMResponseParser {
    private static final Encoding ENCODING = Encodings.newLazyEncodingRegistry().getEncoding(EncodingType.O200K_BASE);

    // Separate find() loops group events by type, so a completion message could come
    // before the file it describes. One matcher visits all tags in response order.
    // For <tool args="App.tsx">Reading</tool>, group(0) is the entire block.
    // group(1) = '<tool args="App.tsx">', group(2) = 'tool', group(3) = ' args="App.tsx"'
    // group(4) = 'Reading', group(5) = '</tool>' (the closing name must match group 2).
    private static final Pattern GENERIC_TAG_PATTERN = Pattern.compile(
            "(<(message|file|tool)(?=\\h|>)([^>\\r\\n]*)>)(.*?)(</\\2>)",
            Pattern.DOTALL
    );

    // Applying this matcher to group(3) above gives group(1) = 'args' and group(2) = 'App.tsx'.
    private static final Pattern ATTRIBUTE_PATTERN = Pattern.compile(
            "\\h+(phase|path|args)=\"([^\"\\r\\n]+)\"\\h*"
    );

    public List<ChatEvent> parseChatEvents(String completeLLMResponse) {
        // Patterns are shared, but each response has its own cursor and sequence.
        Matcher matcher = GENERIC_TAG_PATTERN.matcher(completeLLMResponse);
        List<ChatEvent> events = new ArrayList<>();

        while (matcher.find()) {
            String attributes = matcher.group(3);
            String body = matcher.group(4);
            ChatEvent event = new ChatEvent();

            switch (matcher.group(2)) {
                case "message" -> {
                    String phase = getAttribute(attributes, "phase");
                    if (!List.of("start", "planning", "completed").contains(phase)) {
                        throw new IllegalArgumentException("Invalid message phase");
                    }
                    event.setType(ChatEventType.MESSAGE);
                    event.setMetadata(phase);
                    event.setContent(body.strip());
                }
                case "tool" -> {
                    event.setType(ChatEventType.TOOL_LOG);
                    event.setMetadata(getAttribute(attributes, "args"));
                    event.setContent(body.strip());
                }
                case "file" -> {
                    event.setType(ChatEventType.FILE_EDIT);
                    event.setFilePath(getAttribute(attributes, "path"));
                    // Remove only the two protocol line breaks. Preserve indentation and blank lines.
                    event.setContent(body.replaceFirst("^\\R", "").replaceFirst("\\R\\z", ""));
                }
            }

            // OpenAI reports usage per call, so estimate each stored body without its protocol tags.
            event.setTokensUsed(ENCODING.countTokensOrdinary(event.getContent()));
            event.setSequenceOrder(events.size() + 1);
            events.add(event);
        }
        return events;
    }

    private String getAttribute(String attributes, String name) {
        Matcher matcher = ATTRIBUTE_PATTERN.matcher(attributes);
        if (!matcher.matches() || !matcher.group(1).equals(name)) {
            throw new IllegalArgumentException("Expected a single " + name + " attribute");
        }
        return matcher.group(2);
    }
}
