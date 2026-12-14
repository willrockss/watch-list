package io.kluev.watchlist.infra.nflow;

import com.google.api.services.sheets.v4.Sheets;
import io.nflow.rest.v1.springweb.WorkflowDefinitionResource;
import io.nflow.rest.v1.springweb.WorkflowInstanceResource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

@SuppressWarnings("unused")
@MockitoBean(types = Sheets.class)
@Tag("IntegrationTest")
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "spring.temporal.start-workers=false")
class NflowRestApiIntegrationTest {

    @Autowired
    private WorkflowDefinitionResource workflowDefinitionResource;

    @Autowired
    private WorkflowInstanceResource workflowInstanceResource;

    @LocalServerPort
    private int port;

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgreSQL = new PostgreSQLContainer("postgres:14");

    // nflow.db.* is forwarded from spring.datasource.* via placeholders in application.yaml.
    // @ServiceConnection supplies the container connection through a ConnectionDetails bean only,
    // not through the Environment, so mirror the container settings into spring.datasource.*
    // to keep the placeholders (and thus the nflow pool) pointed at the container.
    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgreSQL::getJdbcUrl);
        registry.add("spring.datasource.username", postgreSQL::getUsername);
        registry.add("spring.datasource.password", postgreSQL::getPassword);
    }

    @Test
    void nflowRestControllersAreRegisteredAsBeans() {
        assertThat(workflowDefinitionResource).isNotNull();
        assertThat(workflowInstanceResource).isNotNull();
    }

    @Test
    void listWorkflowDefinitions_viaStandardNflowRestApi() throws Exception {
        HttpResponse<String> resp = get("/nflow/api/v1/workflow-definition");
        assertThat(resp.statusCode()).isEqualTo(200);
        assertThat(resp.body()).contains("\"type\":\"markWatched\"");
    }

    @Test
    void listWorkflowInstances_viaStandardNflowRestApi() throws Exception {
        HttpResponse<String> resp = get("/nflow/api/v1/workflow-instance");
        assertThat(resp.statusCode()).isEqualTo(200);
    }

    @Test
    void startWorkflowInstance_viaStandardNflowRestApi() throws Exception {
        String body = """
                {
                  "type": "markWatched",
                  "externalId": "nflow-rest-api-test:movie:42",
                  "stateVariables": {
                    "videoType": "MOVIE",
                    "videoId": "42",
                    "videoPath": "",
                    "sendNotification": false
                  }
                }
                """;
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/nflow/api/v1/workflow-instance"))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> resp = HttpClient.newHttpClient().send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).isIn(200, 201);
        assertThat(resp.body()).containsPattern("\"id\"\\s*:\\s*\\d+");
    }

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build();
        return HttpClient.newHttpClient().send(req, HttpResponse.BodyHandlers.ofString());
    }
}