package com.diploma.platform.platformapi.connector;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.diploma.platform.platformapi.connector.ConnectorChatRepository.ChatMessage;
import com.diploma.platform.platformapi.connector.ConnectorRepository.ConnectorRow;
import com.diploma.platform.platformapi.connector.ConnectorRepository.VersionArtifact;
import com.diploma.platform.platformapi.pipeline.PipelineExecutionRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ConnectorChatService {

    private final ConnectorAccess access;
    private final ConnectorRepository connectors;
    private final ConnectorService connectorService;
    private final ConnectorChatRepository chat;
    private final PlaceGeocoder geocoder;
    private final PipelineExecutionRepository executions;
    private final ObjectMapper mapper;
    private final ChatQuestionMailService questionMail;
    private final com.diploma.platform.platformapi.pipeline.PipelineService pipelineService;

    public ConnectorChatService(
            ConnectorAccess access,
            ConnectorRepository connectors,
            ConnectorService connectorService,
            ConnectorChatRepository chat,
            PlaceGeocoder geocoder,
            PipelineExecutionRepository executions,
            ObjectMapper mapper,
            ChatQuestionMailService questionMail,
            @org.springframework.context.annotation.Lazy
            com.diploma.platform.platformapi.pipeline.PipelineService pipelineService) {
        this.access = access;
        this.connectors = connectors;
        this.connectorService = connectorService;
        this.chat = chat;
        this.geocoder = geocoder;
        this.executions = executions;
        this.mapper = mapper;
        this.questionMail = questionMail;
        this.pipelineService = pipelineService;
    }

    @Transactional
    ChatView view(UUID connectorId) {
        access.requireOwned(connectorId);
        if (!researchRunning(connectorId)) {
            reconcile(connectorId);
        }
        return snapshot(connectorId);
    }

    @Transactional
    AnswerResult answer(UUID connectorId, String questionId, String value) {
        access.requireOwned(connectorId);
        if (value == null || value.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Answer is required");
        }
        ChatMessage open = chat.openQuestion(connectorId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Question is no longer open"));
        if (questionId == null || !questionId.equals(open.questionId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Question is no longer open");
        }
        String trimmed = value.trim();
        chat.insert(connectorId, "user", trimmed, open.questionId(), open.paramName(), List.of(), false);
        chat.closeOpen(connectorId);
        if (ResearchChatSupport.researchField(open.paramName())) {
            pipelineService.submitResearchAnswers(
                    connectorId,
                    new com.diploma.platform.platformapi.pipeline.ResearchAnswersRequest(
                            java.util.Map.of(open.paramName(), trimmed)));
            chat.insert(connectorId, "system", "Saved " + open.paramName() + ".", null, open.paramName(), List.of(), false);
            return new AnswerResult(snapshot(connectorId), false);
        }
        boolean created = applyAnswer(connectorId, open.paramName(), trimmed);
        chat.insert(
                connectorId,
                "system",
                created
                        ? "Saved " + open.paramName() + " and created a new version."
                        : "Saved " + open.paramName() + ".",
                null,
                open.paramName(),
                List.of(),
                false);
        reconcile(connectorId);
        boolean restart = chat.openQuestion(connectorId).isEmpty() && failedOnParameter(connectorId);
        return new AnswerResult(snapshot(connectorId), restart);
    }

    @Transactional
    ChatView undo(UUID connectorId) {
        access.requireOwned(connectorId);
        ChatMessage answer = chat.lastUserAnswer(connectorId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "There is no answer to undo"));
        if (!canUndo(connectorId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Answer can no longer be undone");
        }
        String field = answer.paramName();
        chat.deleteAnswerAndAfter(connectorId, answer.seq());
        if (ResearchChatSupport.researchField(field)) {
            pipelineService.retractResearchAnswer(connectorId, field);
            return snapshot(connectorId);
        }
        removeParamAnswer(connectorId, field);
        pipelineService.failWaitingApproval(connectorId, "Missing param " + field);
        reconcile(connectorId);
        return snapshot(connectorId);
    }

    @Transactional
    public void requireResolved(UUID connectorId) {
        reconcile(connectorId);
        List<String> unresolved = currentUnresolved(connectorId);
        if (!unresolved.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Required parameter " + unresolved.getFirst() + " is unresolved");
        }
    }

    public void noteRunFailure(UUID connectorId, String message) {
        chat.insert(connectorId, "system", message, null, null, List.of(), false);
    }

    private void reconcile(UUID connectorId) {
        JsonNode waiting = executions.latestWaitingResearch(connectorId).orElse(null);
        if (waiting != null) {
            reconcileResearch(connectorId, waiting);
            return;
        }
        VersionArtifact latest = connectors.findLatestArtifact(connectorId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Connector not found"));
        if (latest.manifest() == null || latest.manifest().isNull()) {
            return;
        }
        ConnectorRow connector = connectors.findById(connectorId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Connector not found"));
        JsonNode researchInput = connectors.findResearchInput(latest.versionId()).orElse(null);
        String intent = researchContext(researchInput);
        Map<String, String> hints = hints(researchInput);
        String manifestText = latest.manifest().toString();
        Map<String, String> resolved = new LinkedHashMap<>(hints);
        boolean changed = false;
        for (String param : ParamSupport.unresolved(manifestText, hints)) {
            String value = ParamSupport.resolveFromContext(param, connector.name(), intent, hints).orElse(null);
            if (value == null && ParamSupport.coordinateParam(param)) {
                value = coordinateFromPlace(param, connector.name(), intent, resolved);
            }
            if (value != null) {
                resolved.put(param, value);
                changed = true;
            }
        }
        String rewritten = ParamSupport.rewriteTemplates(manifestText);
        if (!rewritten.equals(manifestText)) {
            changed = true;
        }
        if (changed) {
            JsonNode rewrittenManifest = read(rewritten);
            boolean created = connectorService.saveChatManifest(connectorId, rewrittenManifest, resolved);
            chat.insert(
                    connectorId,
                    "system",
                    created ? "Filled missing parameters and created a new version." : "Filled missing parameters.",
                    null,
                    null,
                    List.of(),
                    false);
            latest = connectors.findLatestArtifact(connectorId).orElseThrow();
            hints = hints(connectors.findResearchInput(latest.versionId()).orElse(null));
            manifestText = latest.manifest().toString();
        }
        List<String> unresolved = ParamSupport.unresolved(manifestText, hints);
        if (unresolved.isEmpty()) {
            chat.closeOpen(connectorId);
            return;
        }
        String next = unresolved.getFirst();
        ChatMessage open = chat.openQuestion(connectorId).orElse(null);
        if (open != null && next.equals(open.paramName())) {
            return;
        }
        if (reopenUnanswered(connectorId, "q_" + next)) {
            return;
        }
        chat.closeOpen(connectorId);
        String questionId = "q_" + next;
        UUID messageId = chat.insert(
                connectorId,
                "system",
                prompt(next),
                questionId,
                next,
                ParamSupport.choices(next),
                true);
        questionMail.notifyIfNeeded(connectorId, messageId, prompt(next));
    }

    private boolean applyAnswer(UUID connectorId, String param, String value) {
        VersionArtifact latest = connectors.findLatestArtifact(connectorId).orElseThrow();
        ConnectorRow connector = connectors.findById(connectorId).orElseThrow();
        JsonNode researchInput = connectors.findResearchInput(latest.versionId()).orElse(null);
        Map<String, String> hints = hints(researchInput);
        if (ParamSupport.coordinateParam(param) && !ParamSupport.numeric(value)) {
            PlaceGeocoder.Coordinates coordinates = geocoder.geocode(value)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Could not resolve that place"));
            hints.put("latitude", coordinates.latitude());
            hints.put("longitude", coordinates.longitude());
            hints.put(param, "latitude".equals(param) || "lat".equals(param) ? coordinates.latitude() : coordinates.longitude());
        } else {
            hints.put(param, value);
            if (("latitude".equals(param) || "longitude".equals(param)) && ParamSupport.numeric(value)) {
                hints.put(param, value);
            }
        }
        String rewritten = ParamSupport.rewriteTemplates(latest.manifest().toString());
        return connectorService.saveChatManifest(connectorId, read(rewritten), hints);
    }

    private String coordinateFromPlace(String param, String connectorName, String intent, Map<String, String> hints) {
        if (hints.get(param) != null && !hints.get(param).isBlank()) {
            return hints.get(param);
        }
        String place = ParamSupport.placeFrom(connectorName, intent);
        if (place == null) {
            return null;
        }
        return geocoder.geocode(place).map(coordinates ->
                "longitude".equals(param) || "lon".equals(param) || "lng".equals(param)
                        ? coordinates.longitude()
                        : coordinates.latitude()).orElse(null);
    }

    private boolean failedOnParameter(UUID connectorId) {
        String error = executions.latestFailureSummary(connectorId).orElse(null);
        if (error == null) {
            return false;
        }
        return error.contains("Missing param") || error.contains("Illegal character") || error.contains("{");
    }

    private List<String> currentUnresolved(UUID connectorId) {
        VersionArtifact latest = connectors.findLatestArtifact(connectorId).orElseThrow();
        if (latest.manifest() == null) {
            return List.of();
        }
        Map<String, String> hints = hints(connectors.findResearchInput(latest.versionId()).orElse(null));
        return ParamSupport.unresolved(latest.manifest().toString(), hints);
    }

    private ChatView snapshot(UUID connectorId) {
        VersionArtifact latest = connectors.findLatestArtifact(connectorId).orElseThrow();
        String manifestText = latest.manifest() == null ? "" : latest.manifest().toString();
        List<String> stored = chat.secretRefs(connectorId);
        List<String> missingSecrets = new ArrayList<>();
        for (String ref : ParamSupport.secretRefs(manifestText)) {
            if (!stored.contains(ref)) {
                missingSecrets.add(ref);
            }
        }
        ChatMessage open = chat.openQuestion(connectorId).orElse(null);
        ChatQuestion question = open == null
                ? null
                : new ChatQuestion(open.questionId(), open.paramName(), open.text(), open.choices());
        List<String> unresolved = currentUnresolved(connectorId);
        return new ChatView(
                chat.list(connectorId),
                question,
                missingSecrets,
                open != null || !unresolved.isEmpty(),
                canUndo(connectorId));
    }

    private boolean reopenUnanswered(UUID connectorId, String questionId) {
        ChatMessage previous = chat.lastSystemQuestion(connectorId, questionId).orElse(null);
        if (previous == null || chat.hasUserAnswerAfter(connectorId, previous.seq())) {
            return false;
        }
        chat.closeOpen(connectorId);
        chat.reopen(previous.id());
        return true;
    }

    private boolean researchRunning(UUID connectorId) {
        return executions.findLatestByConnectorId(connectorId)
                .filter(execution -> "RUNNING".equals(execution.status()) && "RESEARCH".equals(execution.currentStage()))
                .isPresent();
    }

    private boolean canUndo(UUID connectorId) {
        if (chat.lastUserAnswer(connectorId).isEmpty()) {
            return false;
        }
        var execution = executions.findLatestByConnectorId(connectorId).orElse(null);
        if (execution == null) {
            return true;
        }
        if ("SUCCESS".equals(execution.status())) {
            return false;
        }
        if ("RUNNING".equals(execution.status())) {
            return "RESEARCH".equals(execution.currentStage());
        }
        return "WAITING_INPUT".equals(execution.status())
                || "WAITING_APPROVAL".equals(execution.status())
                || "FAILED".equals(execution.status());
    }

    private void removeParamAnswer(UUID connectorId, String param) {
        VersionArtifact latest = connectors.findLatestArtifact(connectorId).orElseThrow();
        ObjectNode input = connectors.findResearchInput(latest.versionId())
                .filter(JsonNode::isObject)
                .map(node -> ((ObjectNode) node).deepCopy())
                .orElseGet(mapper::createObjectNode);
        ObjectNode hints = input.with("paramsHints");
        if (param != null) {
            hints.remove(param);
            if (ParamSupport.coordinateParam(param)) {
                hints.remove("latitude");
                hints.remove("longitude");
                hints.remove("lat");
                hints.remove("lon");
                hints.remove("lng");
            }
        }
        if (input.path("answers").isObject() && param != null) {
            ((ObjectNode) input.get("answers")).remove(param);
            ((ObjectNode) input.get("answers")).remove("paramsHints." + param);
        }
        connectors.updateResearchInput(latest.versionId(), input);
    }

    private void reconcileResearch(UUID connectorId, JsonNode research) {
        JsonNode questions = research.path("questions");
        if (!questions.isArray() || questions.isEmpty()) {
            chat.closeOpen(connectorId);
            return;
        }
        VersionArtifact latest = connectors.findLatestArtifact(connectorId).orElseThrow();
        ConnectorRow connector = connectors.findById(connectorId).orElseThrow();
        JsonNode researchInput = connectors.findResearchInput(latest.versionId()).orElse(null);
        String intent = researchContext(researchInput);
        java.util.Map<String, String> resolved = new java.util.LinkedHashMap<>();
        JsonNode ask = null;
        for (JsonNode question : questions) {
            String field = question.path("target").path("field").asText(null);
            if (field == null || field.isBlank()) {
                continue;
            }
            String known = ResearchChatSupport.contextValue(field, connector.name(), intent).orElse(null);
            if (known != null) {
                resolved.put(field, known);
                continue;
            }
            if (ask == null) {
                ask = question;
            }
        }
        if (!resolved.isEmpty()) {
            chat.closeOpen(connectorId);
            pipelineService.submitResearchAnswers(
                    connectorId,
                    new com.diploma.platform.platformapi.pipeline.ResearchAnswersRequest(resolved));
            chat.insert(connectorId, "system", "Filled missing parameters from context.", null, null, List.of(), false);
            return;
        }
        if (ask == null) {
            return;
        }
        String questionId = ask.path("id").asText("q_research");
        String field = ask.path("target").path("field").asText("userIntent");
        ChatMessage open = chat.openQuestion(connectorId).orElse(null);
        if (open != null && questionId.equals(open.questionId())) {
            return;
        }
        if (reopenUnanswered(connectorId, questionId)) {
            return;
        }
        chat.closeOpen(connectorId);
        String prompt = ask.path("prompt").asText("Which value should " + field + " use?");
        UUID messageId = chat.insert(
                connectorId,
                "system",
                prompt,
                questionId,
                field,
                ResearchChatSupport.choices(
                        field,
                        ResearchChatSupport.strings(ask.path("options")),
                        ResearchChatSupport.strings(ask.path("suggestedAnswers"))),
                true);
        questionMail.notifyIfNeeded(connectorId, messageId, prompt);
    }

    private Map<String, String> hints(JsonNode researchInput) {
        Map<String, String> hints = new LinkedHashMap<>();
        if (researchInput == null || !researchInput.path("paramsHints").isObject()) {
            return hints;
        }
        researchInput.path("paramsHints").fields().forEachRemaining(entry -> {
            if (entry.getValue() != null && entry.getValue().isTextual() && !entry.getValue().asText().isBlank()) {
                hints.put(entry.getKey(), entry.getValue().asText());
            }
        });
        return hints;
    }

    private JsonNode read(String json) {
        try {
            return mapper.readTree(json);
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Manifest could not be updated");
        }
    }

    private static String prompt(String param) {
        if (ParamSupport.coordinateParam(param)) {
            return "Which place or coordinate should " + param + " use?";
        }
        return "Which value should " + param + " use?";
    }

    private static String researchContext(JsonNode researchInput) {
        if (researchInput == null) {
            return null;
        }
        String intent = text(researchInput, "userIntent");
        String docs = text(researchInput, "docsText");
        if (intent == null) {
            return docs;
        }
        if (docs == null) {
            return intent;
        }
        return intent + "\n" + docs;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            return null;
        }
        return value.asText();
    }

    record ChatView(
            List<ChatMessage> messages,
            ChatQuestion question,
            List<String> missingSecrets,
            boolean startBlocked,
            boolean canUndoAnswer) {
    }

    record ChatQuestion(String id, String paramName, String prompt, List<String> choices) {
    }

    record AnswerResult(ChatView chat, boolean restart) {
    }
}
