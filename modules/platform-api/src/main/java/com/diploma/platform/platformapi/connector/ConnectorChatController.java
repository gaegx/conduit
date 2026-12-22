package com.diploma.platform.platformapi.connector;

import java.util.UUID;

import com.diploma.platform.platformapi.pipeline.PipelineService;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/connectors/{id}/chat")
class ConnectorChatController {

    private final ConnectorChatService chatService;
    private final PipelineService pipelineService;

    ConnectorChatController(ConnectorChatService chatService, PipelineService pipelineService) {
        this.chatService = chatService;
        this.pipelineService = pipelineService;
    }

    @GetMapping
    ConnectorChatService.ChatView view(@PathVariable UUID id) {
        return chatService.view(id);
    }

    @PostMapping("/answers/undo")
    ConnectorChatService.ChatView undo(@PathVariable UUID id) {
        return chatService.undo(id);
    }

    @PostMapping("/answers")
    ConnectorChatService.ChatView answer(@PathVariable UUID id, @RequestBody ChatAnswerRequest request) {
        ConnectorChatService.AnswerResult result = chatService.answer(
                id,
                request == null ? null : request.questionId(),
                request == null ? null : request.value());
        if (result.restart()) {
            try {
                pipelineService.createExecution(id);
            } catch (RuntimeException ex) {
                String message = ex instanceof ResponseStatusException status && status.getReason() != null
                        ? status.getReason()
                        : "The new version could not be started.";
                chatService.noteRunFailure(id, message);
                if (ex instanceof ResponseStatusException status && status.getStatusCode() == HttpStatus.CONFLICT) {
                    throw ex;
                }
            }
            return chatService.view(id);
        }
        return result.chat();
    }

    record ChatAnswerRequest(String questionId, String value) {
    }
}
