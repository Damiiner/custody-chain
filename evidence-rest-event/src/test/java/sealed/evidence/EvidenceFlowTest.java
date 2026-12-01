package sealed.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import sealed.evidence.events.EventMessage;

/** Test d'intégration : vrai PostgreSQL + vrai RabbitMQ (Testcontainers). Nécessite Docker. */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class EvidenceFlowTest {

    @Container @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container @ServiceConnection
    static RabbitMQContainer rabbit = new RabbitMQContainer("rabbitmq:3.13-management-alpine");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired RabbitTemplate rabbitTemplate;

    private static final String HASH = "b".repeat(64);

    private UUID createEvidence() throws Exception {
        String body = json.writeValueAsString(Map.of("orderId", "order-1", "description", "laptop", "declaredSha256", HASH));
        String resp = mvc.perform(post("/api/v1/evidence").header("X-Investigator-Id", "inv-1")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(resp).get("id").asText());
    }

    private String statusOf(UUID id) throws Exception {
        String resp = mvc.perform(get("/api/v1/evidence/" + id)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(resp).get("status").asText();
    }

    @Test
    void invalidHashReturns400ProblemDetail() throws Exception {
        String body = json.writeValueAsString(Map.of("orderId", "o", "description", "d", "declaredSha256", "xyz"));
        mvc.perform(post("/api/v1/evidence").header("X-Investigator-Id", "inv-1")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors[0].field").value("declaredSha256"));
    }

    @Test
    void unknownIdReturns404() throws Exception {
        mvc.perform(get("/api/v1/evidence/" + UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Not found"));
    }

    @Test
    void transferOnPendingReturns409() throws Exception {
        UUID id = createEvidence();
        String body = json.writeValueAsString(Map.of("fromHolder", "inv-1", "toHolder", "inv-2"));
        mvc.perform(post("/api/v1/evidence/" + id + "/transfers")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict());
    }

    @Test
    void pendingCanBeDeleted() throws Exception {
        UUID id = createEvidence();
        mvc.perform(delete("/api/v1/evidence/" + id)).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/evidence/" + id)).andExpect(status().isNotFound());
    }

    @Test
    void admissionEventSealsEvidenceThenTransferPublishesCustodyEvent() throws Exception {
        UUID id = createEvidence();
        assertThat(statusOf(id)).isEqualTo("PENDING");

        // 1) admission.completed (comme l'orchestrateur) -> le listener passe l'item à SEALED
        EventMessage event = new EventMessage(UUID.randomUUID(), "admission.completed", id, Instant.now(), Map.of());
        rabbitTemplate.convertAndSend("sealed.events", "admission.completed", event);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(statusOf(id)).isEqualTo("SEALED"));

        // 2) SEALED est final : PATCH et DELETE -> 409
        mvc.perform(patch("/api/v1/evidence/" + id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"description\":\"changed\"}")).andExpect(status().isConflict());
        mvc.perform(delete("/api/v1/evidence/" + id)).andExpect(status().isConflict());

        // 3) transfert valide -> 201 et custody.transferred arrive dans ledger.q
        String body = json.writeValueAsString(Map.of("fromHolder", "inv-1", "toHolder", "inv-2", "reason", "lab"));
        mvc.perform(post("/api/v1/evidence/" + id + "/transfers")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());

        boolean foundCustodyEvent = false;
        for (int i = 0; i < 2 && !foundCustodyEvent; i++) {      // ledger.q reçoit aussi admission.completed (#)
            Message m = rabbitTemplate.receive("ledger.q", 5000);
            assertThat(m).isNotNull();
            JsonNode n = json.readTree(m.getBody());
            foundCustodyEvent = "custody.transferred".equals(n.get("type").asText())
                    && id.toString().equals(n.get("evidenceId").asText());
        }
        assertThat(foundCustodyEvent).isTrue();

        // 4) l'historique des transferts
        mvc.perform(get("/api/v1/evidence/" + id + "/transfers"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].toHolder").value("inv-2"));
        assertThat(statusOf(id)).isEqualTo("SEALED");
    }
}
