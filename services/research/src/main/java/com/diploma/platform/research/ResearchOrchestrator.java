package com.diploma.platform.research;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.diploma.platform.research.api.StudyRequest;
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
import com.diploma.platform.research.gap.DetectedGap;
import com.diploma.platform.research.gap.GapDetector;
import com.diploma.platform.research.gap.QuestionBuilder;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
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
    private final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());
    private final RestClient restClient;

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
            AnswerApplier answerApplier) {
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
        this.restClient = RestClient.create();
    }

    public ResearchResult run(StudyRequest request) {
        if (request == null) {
            return ResearchResult.failed("INPUT_INVALID", "Request body is required", List.of());
        }

        AnswerApplier.EffectiveInput effective = answerApplier.apply(request);
        List<String> warnings = new ArrayList<>();

        ObjectNode apiModel;
        try {
            apiModel = buildApiModel(request, effective, warnings);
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

        OperationSelection selection;
        try {
            selection = operationSelector.select(
                    apiModel,
                    effective.userIntent(),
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

        List<DetectedGap> gaps = gapDetector.detect(
                apiModel,
                effective.userIntent(),
                effective.transportHint(),
                effective.pollingIntervalHint(),
                effective.selectedOperationId(),
                effective.credentialsHints(),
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
        Map<String, String> params = request.paramsHints() == null ? Map.of() : request.paramsHints();
        String intentForCompose = enrichIntentWithInterval(effective.userIntent(), effective.pollingIntervalHint());

        String manifestYaml;
        try {
            manifestYaml = manifestComposer.compose(
                    apiModel,
                    operation,
                    intentForCompose,
                    params,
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

        return ResearchResult.success(apiModel, manifestYaml, warnings, confidence, selectedIds, publish);
    }

    private ObjectNode buildApiModel(
            StudyRequest request,
            AnswerApplier.EffectiveInput effective,
            List<String> warnings) {
        boolean hasOpenApiInline = notBlank(request.openapiInline());
        boolean hasOpenApiUrl = notBlank(effective.openapiUrl()) || notBlank(request.openapiUrl());
        boolean hasDocsText = notBlank(request.docsText());
        boolean hasSourceUrl = notBlank(request.sourceUrl());
        boolean hasGithubSource = request.githubSource() != null;

        int sources = countTrue(hasOpenApiInline, hasOpenApiUrl, hasDocsText, hasGithubSource);
        if (sources > 1) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Provide only one of openapiInline, openapiUrl, docsText, githubSource");
        }

        if (hasOpenApiInline) {
            warnings.add("Used openapiInline");
            return openApiParser.parse(request.openapiInline());
        }
        if (hasOpenApiUrl) {
            String url = notBlank(effective.openapiUrl()) ? effective.openapiUrl() : request.openapiUrl();
            warnings.add("Fetched OpenAPI from openapiUrl");
            return openApiParser.parse(fetchText(url));
        }
        if (hasGithubSource) {
            return fromGithub(request.githubSource(), effective.userIntent(), warnings);
        }
        if (hasDocsText) {
            warnings.add("Extracted ApiModel from docsText via LLM");
            return docsExtractor.extract(request.docsText(), effective.userIntent());
        }
        if (hasSourceUrl) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "sourceUrl fetch is not enabled; use githubSource, docsText, or openapiInline/openapiUrl");
        }
        throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Provide openapiInline, openapiUrl, docsText, or githubSource");
    }

    private ObjectNode fromGithub(GithubSource source, String userIntent, List<String> warnings) {
        if (source.kind() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "githubSource.kind is required (OPENAPI|DOCS)");
        }
        String content = githubClient.readFile(source.toFileRef());
        if (source.kind() == GithubSourceKind.OPENAPI) {
            warnings.add("Fetched OpenAPI from GitHub " + source.owner() + "/" + source.repo() + ":" + source.path());
            return openApiParser.parse(content);
        }
        warnings.add("Fetched docs from GitHub " + source.owner() + "/" + source.repo() + ":" + source.path());
        return docsExtractor.extract(content, userIntent);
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
            String body = restClient.get()
                    .uri(url)
                    .accept(MediaType.APPLICATION_JSON, MediaType.TEXT_PLAIN, MediaType.ALL)
                    .retrieve()
                    .body(String.class);
            if (body == null || body.isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "openapiUrl returned empty body");
            }
            return body;
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Failed to fetch openapiUrl: " + e.getMessage());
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
