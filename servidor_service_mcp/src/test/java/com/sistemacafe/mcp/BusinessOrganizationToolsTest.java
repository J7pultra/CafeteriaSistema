package com.sistemacafe.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sistemacafe.mcp.client.BackendApiClient;
import com.sistemacafe.mcp.tools.BusinessOrganizationTools;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BusinessOrganizationToolsTest {

    @Mock
    private BackendApiClient backendApiClient;

    @Test
    void consultarInfoNegocio_returnsPublicInformation() {
        BusinessOrganizationTools tools = new BusinessOrganizationTools(backendApiClient);
        Map<String, Object> result = tools.consultarInfoNegocio("horarios");
        assertEquals("horarios", result.get("temaConsultado"));
        assertTrue(result.get("contenido") instanceof List<?>);
        assertFalse(((List<?>) result.get("contenido")).isEmpty());
    }

    @Test
    void consultarEstructuraOrganizacional_filtersByRoleStrictly() {
        BusinessOrganizationTools tools = new BusinessOrganizationTools(backendApiClient);

        Map<String, Object> customerView = tools.consultarEstructuraOrganizacional("ROLE_CUSTOMER");
        assertEquals("CUSTOMER", customerView.get("nivelAcceso"));
        assertTrue(customerView.containsKey("canalesAtencion"));
        assertFalse(customerView.containsKey("organigrama"));
        assertFalse(customerView.containsKey("baristasRegistrados"));

        Map<String, Object> baristaView = tools.consultarEstructuraOrganizacional("ROLE_BARISTA");
        assertEquals("BARISTA", baristaView.get("nivelAcceso"));
        assertTrue(baristaView.containsKey("estructuraOperativa"));
        assertFalse(baristaView.containsKey("baristasRegistrados"));

        when(backendApiClient.getBaristas()).thenReturn(List.of(
                Map.of("username", "barista1", "enabled", true, "roles", List.of("ROLE_BARISTA"))
        ));
        Map<String, Object> adminView = tools.consultarEstructuraOrganizacional("ROLE_ADMIN");
        assertEquals("ADMIN", adminView.get("nivelAcceso"));
        assertTrue(adminView.containsKey("organigrama"));
        assertEquals(1, adminView.get("totalBaristas"));
    }

    @Test
    void unwrapDataNode_handlesWrappedAndLegacyPayloads() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        BackendApiClient client = new BackendApiClient("http://localhost:8080", "admin", "admin123", mapper);

        String wrapped = """
                {"success":true,"status":200,"data":{"content":[{"sku":"PRD-01"}],"totalElements":1}}
                """;
        JsonNode unwrapped = client.unwrapDataNode(wrapped);
        assertTrue(unwrapped.has("content"));
        assertEquals("PRD-01", unwrapped.get("content").get(0).get("sku").asText());

        String legacy = """
                {"sku":"PRD-LEGACY","name":"Americano"}
                """;
        JsonNode legacyNode = client.unwrapDataNode(legacy);
        assertEquals("PRD-LEGACY", legacyNode.get("sku").asText());
    }
}
