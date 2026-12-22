package com.diploma.platform.platformapi.secret;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@ExtendWith(MockitoExtension.class)
class SecretApiTest {

    private static final String PLAINTEXT = "ow-live-secret-value";

    @Mock
    private SecretService secretService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new SecretController(
                secretService,
                org.mockito.Mockito.mock(com.diploma.platform.platformapi.connector.ConnectorAccess.class))).build();
    }

    @Test
    void getSecretsReturnsRefsWithoutValues() throws Exception {
        UUID connectorId = UUID.randomUUID();
        when(secretService.listRefs(connectorId)).thenReturn(List.of("OPENWEATHER_API_KEY"));

        mockMvc.perform(get("/api/connectors/{id}/secrets", connectorId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refs[0]").value("OPENWEATHER_API_KEY"))
                .andExpect(jsonPath("$.secrets").doesNotExist())
                .andExpect(content().string(not(containsString(PLAINTEXT))));
    }

    @Test
    void putSecretsUpsertsAndDoesNotEchoValues() throws Exception {
        UUID connectorId = UUID.randomUUID();
        when(secretService.upsert(eq(connectorId), eq(Map.of("OPENWEATHER_API_KEY", PLAINTEXT))))
                .thenReturn(List.of("OPENWEATHER_API_KEY"));

        mockMvc.perform(put("/api/connectors/{id}/secrets", connectorId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"secrets\":{\"OPENWEATHER_API_KEY\":\"" + PLAINTEXT + "\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refs[0]").value("OPENWEATHER_API_KEY"))
                .andExpect(content().string(not(containsString(PLAINTEXT))));

        verify(secretService).upsert(eq(connectorId), eq(Map.of("OPENWEATHER_API_KEY", PLAINTEXT)));
    }
}
