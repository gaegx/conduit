package com.diploma.platform.platformapi.pipeline;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class PipelineControllerTest {

    @Mock
    private PipelineService pipelineService;

    @Mock
    private PipelineLogReader logReader;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        ObjectMapper mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        mockMvc = MockMvcBuilders.standaloneSetup(new PipelineController(pipelineService, logReader, org.mockito.Mockito.mock(com.diploma.platform.platformapi.connector.ConnectorAccess.class)))
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .build();
    }

    @Test
    void getLogsReturnsContractShape() throws Exception {
        UUID connectorId = UUID.randomUUID();
        UUID executionId = UUID.randomUUID();
        ObjectNode payload = objectMapper.createObjectNode().put("source", "connector-runner");
        when(logReader.findLatestLogs(connectorId)).thenReturn(new PipelineLogsResponse(
                executionId,
                List.of(new PipelineLogResponse(
                        1L,
                        "SANDBOX",
                        "INFO",
                        "starting sandbox",
                        Instant.parse("2026-12-20T12:00:00Z"),
                        payload))));

        mockMvc.perform(get("/api/connectors/{connectorId}/pipeline/logs", connectorId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.executionId").value(executionId.toString()))
                .andExpect(jsonPath("$.logs[0].id").value(1))
                .andExpect(jsonPath("$.logs[0].stage").value("SANDBOX"))
                .andExpect(jsonPath("$.logs[0].level").value("INFO"))
                .andExpect(jsonPath("$.logs[0].message").value("starting sandbox"))
                .andExpect(jsonPath("$.logs[0].createdAt").value("2026-12-20T12:00:00Z"))
                .andExpect(jsonPath("$.logs[0].payload.source").value("connector-runner"));
    }

    @Test
    void getLogsAllowsNullPayload() throws Exception {
        UUID connectorId = UUID.randomUUID();
        UUID executionId = UUID.randomUUID();
        when(logReader.findLatestLogs(connectorId)).thenReturn(new PipelineLogsResponse(
                executionId,
                List.of(new PipelineLogResponse(
                        2L,
                        "TEST",
                        "ERROR",
                        "failed",
                        Instant.parse("2026-12-20T12:00:01Z"),
                        null))));

        mockMvc.perform(get("/api/connectors/{connectorId}/pipeline/logs", connectorId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.logs[0].payload").value(nullValue()));
    }

    @Test
    void getLogsReturns404WhenNoExecution() throws Exception {
        UUID connectorId = UUID.randomUUID();
        when(logReader.findLatestLogs(connectorId))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Pipeline execution not found"));

        mockMvc.perform(get("/api/connectors/{connectorId}/pipeline/logs", connectorId))
                .andExpect(status().isNotFound());
    }
}
