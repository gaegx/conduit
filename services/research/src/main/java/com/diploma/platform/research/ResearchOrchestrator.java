package com.diploma.platform.research;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.diploma.platform.research.api.StudyRequest;
import com.diploma.platform.research.fetch.SsrfBlockedException;
import com.diploma.platform.research.fetch.UrlFetcher;
import com.diploma.platform.research.github.ConnectorPublisher;
import com.diploma.platform.research.github.GithubClient;
import com.diploma.platform.research.github.GithubSource;
import com.diploma.platform.research.github.GithubSourceKind;
import com.diploma.platform.research.llm.DocsExtractor;
import com.diploma.platform.research.openapi.OpenApiToApiModelParser;
import com.diploma.platform.research.pipeline.ManifestComposer;
import com.diploma.platform.research.pipeline.ManifestCritic;
import com.diploma.platform.research.pipeline.OperationSelection;
import com.diploma.platform.research.pipeline.OperationSelector;
import com.diploma.platform.research.pipeline.ParameterResolver;
import com.diploma.platform.research.gap.DetectedGap;
import com.diploma.platform.research.gap.GapDetector;
import com.diploma.platform.research.gap.QuestionBuilder;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Sync Research pipeline: acquire → model → select → gap check → compose → critic.
 * Codegen is out of scope.
 */
@Service
public class ResearchOrchestrator {

    private final OpenApiToApiModelParser openApiParser;
    private final DocsExtractor docsExtractor;
    private final OperationSelector operationSelector;
    private final ManifestComposer manifestComposer;
    private final ManifestCritic manifestCritic;
    private final GithubClient githubClient;
    private final ConnectorPublisher connectorPublisher;
    private final GapDetector gapDetector;
    private final QuestionBuilder questionBuilder;
    private final AnswerApplier answerApplier;
    private final UrlFetcher urlFetcher;
    private final ParameterResolver parameterResolver;
    private final com.diploma.platform.research.llm.IntentTranslator intentTranslator;
    private final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());
    private final com.diploma.platform.research.pipeline.WebsocketDocsFinder websocketDocs;

    public ResearchOrchestrator(
            OpenApiToApiModelParser openApiParser,
            DocsExtractor docsExtractor,
            OperationSelector operationSelector,
            ManifestComposer manifestComposer,
            ManifestCritic manifestCritic,
            GithubClient githubClient,
            ConnectorPublisher connectorPublisher,
            GapDetector gapDetector,
            QuestionBuilder questionBuilder,
            AnswerApplier answerApplier,
            UrlFetcher urlFetcher,
            ParameterResolver parameterResolver,
            com.diploma.platform.research.llm.IntentTranslator intentTranslator) {
        this.openApiParser = openApiParser;
        this.docsExtractor = docsExtractor;
        this.operationSelector = operationSelector;
        this.manifestComposer = manifestComposer;
        this.manifestCritic = manifestCritic;
        this.githubClient = githubClient;
        this.connectorPublisher = connectorPublisher;
        this.gapDetector = gapDetector;
        this.questionBuilder = questionBuilder;
        this.answerApplier = answerApplier;
        this.urlFetcher = urlFetcher;
        this.parameterResolver = parameterResolver;
        this.intentTranslator = intentTranslator;
        this.websocketDocs = new com.diploma.platform.research.pipeline.WebsocketDocsFinder(
                urlFetcher, new ObjectMapper());
    }

    public ResearchResult run(StudyRequest request) {
        if (request == null) {
            return ResearchResult.failed("INPUT_INVALID", "Request body is required", List.of());
        }

        AnswerApplier.EffectiveInput effective = answerApplier.apply(request);
        List<String> warnings = new ArrayList<>();

        ObjectNode apiModel;
        Acquired acquired;
        try {
            acquired = buildApiModel(request, effective, warnings);
            apiModel = acquired.model();
        } catch (SsrfBlockedException e) {
            return ResearchResult.failed("SSRF_BLOCKED", e.getMessage(), warnings);
        } catch (ResponseStatusException e) {
            if (e.getStatusCode() == HttpStatus.BAD_REQUEST) {
                return ResearchResult.failed("INPUT_INVALID", reason(e), warnings);
            }
            if (e.getStatusCode() == HttpStatus.SERVICE_UNAVAILABLE) {
                return ResearchResult.failed("LLM_UNAVAILABLE", reason(e), warnings);
            }
            return ResearchResult.failed("FETCH_FAILED", reason(e), warnings);
        }

        answerApplier.patchApiModel(apiModel, effective);

        String userIntent = effective.userIntent();
        if ((userIntent == null || userIntent.isBlank()) && notBlank(request.docsText())) {
            userIntent = request.docsText();
            warnings.add("Used documentation text as the collection goal");
        } else {
            String translated = intentTranslator.toDocumentationLanguage(
                    userIntent,
                    request.connectorName(),
                    documentationSample(apiModel));
            if (translated != null && userIntent != null && !translated.equals(userIntent)) {
                warnings.add("Translated intent to the documentation language");
            }
            userIntent = translated;
        }

        OperationSelection selection;
        try {
            selection = operationSelector.select(
                    apiModel,
                    userIntent,
                    effective.transportHint(),
                    effective.selectedOperationId());
        } catch (ResponseStatusException e) {
            List<DetectedGap> gaps = List.of(new DetectedGap(GapCode.NO_CONNECTOR_CANDIDATE, reason(e)));
            return ResearchResult.needsInput(
                    apiModel,
                    warnings,
                    apiModel.path("confidence").asDouble(0.0),
                    List.of(),
                    questionBuilder.build(gaps));
        }

        List<String> selectedIds = selection.selected().stream()
                .map(op -> op.path("id").asText())
                .toList();

        JsonNode selectedOperation = selection.selected().isEmpty() ? null : selection.selected().getFirst();
        Map<String, String> resolvedParams = parameterResolver.resolve(
                apiModel,
                selectedOperation,
                userIntent,
                request.connectorName(),
                effective.paramsHints());

        if (selectedOperation instanceof ObjectNode selectedObject && wantsWebsocket(effective, selectedObject)) {
            applyWebsocket(selectedObject, effective, acquired, resolvedParams, userIntent, warnings);
        }

        List<DetectedGap> gaps = gapDetector.detect(
                apiModel,
                userIntent,
                effective.transportHint(),
                effective.pollingIntervalHint(),
                effective.selectedOperationId(),
                effective.credentialsHints(),
                resolvedParams,
                selection.selected(),
                selection.ambiguous(),
                selection.candidateIds());

        if (!gaps.isEmpty()) {
            appendModelWarnings(apiModel, warnings);
            return ResearchResult.needsInput(
                    apiModel,
                    warnings,
                    apiModel.path("confidence").asDouble(0.0),
                    selectedIds,
                    questionBuilder.build(gaps));
        }

        JsonNode operation = selection.selected().getFirst();
        String intentForCompose = enrichIntentWithInterval(userIntent, effective.pollingIntervalHint());
        noteResolvedParams(effective.paramsHints(), resolvedParams, warnings);

        String manifestYaml;
        try {
            manifestYaml = manifestComposer.compose(
                    apiModel,
                    operation,
                    intentForCompose,
                    resolvedParams,
                    effective.credentialsHints());
            manifestCritic.critique(manifestYaml);
        } catch (ResponseStatusException e) {
            return ResearchResult.failed("CRITIC_REJECT", reason(e), warnings);
        }

        appendModelWarnings(apiModel, warnings);
        double confidence = apiModel.path("confidence").asDouble(0.5);

        ConnectorPublisher.PublishResult publish = null;
        if (request.githubPublish() != null) {
            String connectorId = readConnectorId(manifestYaml);
            publish = connectorPublisher.publish(request.githubPublish(), connectorId, apiModel, manifestYaml);
            warnings.add("Published connector package to GitHub ("
                    + publish.packageKind() + ") at "
                    + publish.owner() + "/" + publish.repo() + "@" + publish.branch());
        }

        return ResearchResult.success(
                apiModel, manifestYaml, warnings, confidence, selectedIds, publish, resolvedParams);
    }

    private Acquired buildApiModel(
            StudyRequest request,
            AnswerApplier.EffectiveInput effective,
            List<String> warnings) {
        boolean hasOpenApiInline = notBlank(request.openapiInline());
        boolean hasOpenApiUrl = notBlank(effective.openapiUrl()) || notBlank(request.openapiUrl());
        boolean hasDocsText = notBlank(request.docsText());
        boolean hasSourceUrl = notBlank(request.sourceUrl());
        boolean hasGithubSource = request.githubSource() != null;

        int sources = countTrue(hasOpenApiInline, hasOpenApiUrl, hasDocsText, hasGithubSource, hasSourceUrl);
        if (sources > 1) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Provide only one of openapiInline, openapiUrl, docsText, githubSource, sourceUrl");
        }

        if (hasOpenApiInline) {
            warnings.add("Used openapiInline");
            return new Acquired(openApiParser.parse(request.openapiInline()), request.openapiInline(), null);
        }
        if (hasOpenApiUrl) {
            String url = notBlank(effective.openapiUrl()) ? effective.openapiUrl() : request.openapiUrl();
            warnings.add("Fetched OpenAPI from openapiUrl");
            String body = fetchText(url);
            return new Acquired(openApiParser.parse(body), body, url);
        }
        if (hasGithubSource) {
            return fromGithub(request.githubSource(), effective.userIntent(), warnings);
        }
        if (hasDocsText) {
            warnings.add("Extracted ApiModel from docsText via LLM");
            return new Acquired(
                    docsExtractor.extract(request.docsText(), effective.userIntent()),
                    request.docsText(),
                    null);
        }
        if (hasSourceUrl) {
            String body = fetchText(request.sourceUrl());
            if (looksLikeOpenApi(body)) {
                warnings.add("Fetched OpenAPI from sourceUrl");
                return new Acquired(openApiParser.parse(body), body, request.sourceUrl());
            }
            warnings.add("Extracted ApiModel from sourceUrl docs via LLM");
            return new Acquired(
                    docsExtractor.extract(body, effective.userIntent()),
                    body,
                    request.sourceUrl());
        }
        throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Provide openapiInline, openapiUrl, docsText, githubSource, or sourceUrl");
    }

    private Acquired fromGithub(GithubSource source, String userIntent, List<String> warnings) {
        if (source.kind() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "githubSource.kind is required (OPENAPI|DOCS)");
        }
        String content = githubClient.readFile(source.toFileRef());
        if (source.kind() == GithubSourceKind.OPENAPI) {
            warnings.add("Fetched OpenAPI from GitHub " + source.owner() + "/" + source.repo() + ":" + source.path());
            return new Acquired(openApiParser.parse(content), content, null);
        }
        warnings.add("Fetched docs from GitHub " + source.owner() + "/" + source.repo() + ":" + source.path());
        return new Acquired(docsExtractor.extract(content, userIntent), content, null);
    }

    private static boolean wantsWebsocket(AnswerApplier.EffectiveInput effective, JsonNode operation) {
        if (effective.transportHint() != null && "websocket".equalsIgnoreCase(effective.transportHint().trim())) {
            return true;
        }
        String candidate = operation.path("connectorCandidate").asText("");
        String transport = operation.path("transport").asText("");
        return "websocket".equalsIgnoreCase(candidate) || "websocket".equalsIgnoreCase(transport);
    }

    private void applyWebsocket(
            ObjectNode operation,
            AnswerApplier.EffectiveInput effective,
            Acquired acquired,
            Map<String, String> params,
            String userIntent,
            List<String> warnings) {
        if (effective.wssUrlOverride() != null && !effective.wssUrlOverride().isBlank()) {
            operation.put("url", effective.wssUrlOverride().trim());
            operation.put("connectorCandidate", "websocket");
            return;
        }
        String existing = operation.path("url").asText("");
        if (existing.startsWith("wss://") || existing.startsWith("ws://")) {
            return;
        }
        websocketDocs.find(acquired.sourceUrl(), acquired.docsText(), operation, params, userIntent)
                .ifPresent(found -> {
                    operation.put("url", found.url());
                    operation.put("channel", found.channel());
                    operation.put("connectorCandidate", "websocket");
                    operation.set("responseSchema", found.responseSchema());
                    warnings.add("Found WebSocket URL in documentation");
                });
    }

    private record Acquired(ObjectNode model, String docsText, String sourceUrl) {
    }

    private boolean looksLikeOpenApi(String body) {
        if (body == null || body.isBlank()) {
            return false;
        }
        try {
            JsonNode root = yamlMapper.readTree(body);
            return root != null && root.isObject() && (root.has("openapi") || root.has("swagger"));
        } catch (Exception e) {
            return false;
        }
    }

    private static String documentationSample(JsonNode apiModel) {
        if (apiModel == null || apiModel.isMissingNode()) {
            return "";
        }
        StringBuilder sample = new StringBuilder();
        JsonNode api = apiModel.path("api");
        appendSample(sample, api.path("title").asText(""));
        appendSample(sample, api.path("description").asText(""));
        JsonNode operations = apiModel.path("operations");
        if (operations.isArray()) {
            for (JsonNode operation : operations) {
                appendSample(sample, operation.path("id").asText(""));
                appendSample(sample, operation.path("path").asText(""));
                appendSample(sample, operation.path("summary").asText(""));
                appendSample(sample, operation.path("description").asText(""));
                if (sample.length() > 4000) {
                    break;
                }
            }
        }
        return sample.length() > 4000 ? sample.substring(0, 4000) : sample.toString();
    }

    private static void appendSample(StringBuilder sample, String value) {
        if (value == null || value.isBlank()) {
            return;
        }
        if (!sample.isEmpty()) {
            sample.append('\n');
        }
        sample.append(value.trim());
    }

    private static String enrichIntentWithInterval(String userIntent, String pollingIntervalHint) {
        if (pollingIntervalHint == null || pollingIntervalHint.isBlank()) {
            return userIntent;
        }
        String intent = userIntent == null ? "" : userIntent;
        if (intent.toLowerCase().contains("every")) {
            return intent;
        }
        return intent + " every " + pollingIntervalHint.trim();
    }

    private String readConnectorId(String manifestYaml) {
        try {
            JsonNode tree = yamlMapper.readTree(manifestYaml);
            String id = tree.path("metadata").path("id").asText(null);
            if (id == null || id.isBlank()) {
                throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "manifest metadata.id missing");
            }
            return id;
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Cannot read metadata.id from manifest");
        }
    }

    private String fetchText(String url) {
        try {
            return urlFetcher.fetchText(url);
        } catch (SsrfBlockedException e) {
            throw e;
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Failed to fetch URL: " + e.getMessage());
        }
    }

    private void appendModelWarnings(ObjectNode apiModel, List<String> warnings) {
        JsonNode modelWarnings = apiModel.get("warnings");
        if (modelWarnings instanceof ArrayNode arrayNode) {
            for (JsonNode warning : arrayNode) {
                warnings.add(warning.asText());
            }
        }
    }

    private static String reason(ResponseStatusException e) {
        return e.getReason() == null ? e.getMessage() : e.getReason();
    }

    private static void noteResolvedParams(
            Map<String, String> hints,
            Map<String, String> resolved,
            List<String> warnings) {
        Map<String, String> original = hints == null ? Map.of() : hints;
        List<String> filled = new ArrayList<>();
        for (Map.Entry<String, String> entry : resolved.entrySet()) {
            String previous = original.get(entry.getKey());
            if (previous == null || previous.isBlank()) {
                filled.add(entry.getKey());
            }
        }
        if (!filled.isEmpty()) {
            warnings.add("Resolved parameters from context: " + String.join(", ", filled));
        }
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static int countTrue(boolean... values) {
        int count = 0;
        for (boolean value : values) {
            if (value) {
                count++;
            }
        }
        return count;
    }
}
