package com.diploma.platform.platformapi.records;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import com.diploma.platform.platformapi.connector.ConnectorAccess;
import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/connectors/{connectorId}")
class ConnectorRecordsController {

    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("yyyyMMddHHmm").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("yyyyMMddHH").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);

    private final ConnectorAccess access;
    private final RestClient analytics;
    private final String bucket;
    private final String artifactsType;

    ConnectorRecordsController(
            ConnectorAccess access,
            @Value("${app.analytics.base-url:http://localhost:8082}") String analyticsBaseUrl,
            @Value("${app.artifacts.bucket:connectors}") String bucket,
            @Value("${app.artifacts.type:local}") String artifactsType) {
        this.access = access;
        this.analytics = RestClient.builder().baseUrl(analyticsBaseUrl).build();
        this.bucket = bucket;
        this.artifactsType = artifactsType;
    }

    @GetMapping("/records")
    RecordsResponse records(
            @PathVariable UUID connectorId,
            @RequestParam(defaultValue = "hour") String window,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        access.requireOwned(connectorId);
        String normalized = normalizeWindow(window);
        JsonNode records = analytics.get()
                .uri(uri -> uri.path("/api/records")
                        .queryParam("connectorId", connectorId)
                        .queryParam("window", normalized)
                        .build())
                .header(HttpHeaders.AUTHORIZATION, authorization)
                .retrieve()
                .body(JsonNode.class);
        return new RecordsResponse(normalized, archiveUri(connectorId, normalized, Instant.now()), records);
    }

    @GetMapping(value = "/records.csv", produces = "text/csv")
    ResponseEntity<String> recordsCsv(
            @PathVariable UUID connectorId,
            @RequestParam(defaultValue = "hour") String window,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        access.requireOwned(connectorId);
        String normalized = normalizeWindow(window);
        String csv = analytics.get()
                .uri(uri -> uri.path("/api/records.csv")
                        .queryParam("connectorId", connectorId)
                        .queryParam("window", normalized)
                        .build())
                .header(HttpHeaders.AUTHORIZATION, authorization)
                .retrieve()
                .body(String.class);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/csv"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"records-" + normalized + ".csv\"")
                .body(csv == null ? "" : csv);
    }

    private static String normalizeWindow(String window) {
        String value = window == null ? "" : window.trim().toLowerCase();
        if (!List.of("minute", "hour", "day").contains(value)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "window must be minute, hour, or day");
        }
        return value;
    }

    private String archiveUri(UUID connectorId, String window, Instant now) {
        String stamp = switch (window) {
            case "minute" -> MINUTE.format(now.truncatedTo(ChronoUnit.MINUTES));
            case "day" -> DAY.format(now.truncatedTo(ChronoUnit.DAYS));
            default -> HOUR.format(now.truncatedTo(ChronoUnit.HOURS));
        };
        String key = "collected/" + connectorId + "/" + window + "/" + stamp + ".csv";
        if ("s3".equalsIgnoreCase(artifactsType)) {
            return "s3://" + bucket + "/" + key;
        }
        return key;
    }

    record RecordsResponse(String window, String archiveUri, JsonNode records) {
    }
}
