package sealed.orchestrator.flow;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import sealed.integrity.v1.UploadResult;
import sealed.integrity.v1.VerifyHashResponse;
import sealed.orchestrator.client.CourtClient;
import sealed.orchestrator.client.EvidenceClient;
import sealed.orchestrator.client.IntegrityClient;
import sealed.orchestrator.publisher.AdmissionEventPublisher;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Integration test (P1): the whole HTTP layer of the orchestrator with stubbed downstream calls. */
@SpringBootTest
@AutoConfigureMockMvc
class AdmissionFlowIT {

    private static final String SHA = "d".repeat(64);
    private static final UUID ID = UUID.randomUUID();

    @Autowired
    MockMvc mvc;

    @MockBean
    CourtClient court;
    @MockBean
    EvidenceClient evidence;
    @MockBean
    IntegrityClient integrity;
    @MockBean
    AdmissionEventPublisher publisher;

    private static MockMultipartFile metadata(String json) {
        return new MockMultipartFile("metadata", "", MediaType.APPLICATION_JSON_VALUE, json.getBytes());
    }

    private static MockMultipartFile image() {
        return new MockMultipartFile("file", "laptop.img", MediaType.APPLICATION_OCTET_STREAM_VALUE, new byte[]{9, 8, 7});
    }

    private void downstreamOk() {
        when(evidence.create(anyString(), anyString(), anyString(), anyString())).thenReturn(ID);
        when(integrity.upload(eq(ID.toString()), any()))
                .thenReturn(UploadResult.newBuilder().setSha256(SHA).setSizeBytes(3).build());
        when(integrity.verifyHash(ID.toString(), SHA)).thenReturn(VerifyHashResponse.newBuilder().setMatch(true).build());
    }

    @Test
    void admissionAnswers202WithLocation() throws Exception {
        downstreamOk();
        mvc.perform(multipart("/api/v1/admissions")
                        .file(metadata("{\"orderId\":\"ORD-1\",\"description\":\"Laptop\",\"declaredSha256\":\"" + SHA + "\"}"))
                        .file(image())
                        .header("X-Investigator-Id", "inv-1"))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Location", "/api/v1/admissions/" + ID))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.sha256").value(SHA));
        verify(court).validateSeizureOrder("ORD-1");
    }

    @Test
    void invalidMetadataAnswers400ProblemDetail() throws Exception {
        mvc.perform(multipart("/api/v1/admissions")
                        .file(metadata("{\"orderId\":\"ORD-1\"}"))
                        .file(image())
                        .header("X-Investigator-Id", "inv-1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").exists());
    }

    @Test
    void hashMismatchAnswers422() throws Exception {
        downstreamOk();
        when(integrity.verifyHash(ID.toString(), SHA)).thenThrow(new HashMismatchException("DATA_LOSS"));
        mvc.perform(multipart("/api/v1/admissions")
                        .file(metadata("{\"orderId\":\"ORD-1\",\"description\":\"Laptop\",\"declaredSha256\":\"" + SHA + "\"}"))
                        .file(image())
                        .header("X-Investigator-Id", "inv-1"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.title").value("Hash mismatch: evidence rejected"));
        verify(evidence).reject(ID);
    }

    @Test
    void courtUnavailableAnswers503WithRetryAfter() throws Exception {
        when(court.validateSeizureOrder("ORD-1")).thenThrow(new CourtUnavailableException("down", null));
        mvc.perform(multipart("/api/v1/admissions")
                        .file(metadata("{\"orderId\":\"ORD-1\",\"description\":\"Laptop\",\"declaredSha256\":\"" + SHA + "\"}"))
                        .file(image())
                        .header("X-Investigator-Id", "inv-1"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "15"))
                .andExpect(jsonPath("$.status").value(503));
    }

    @Test
    void statusIsReadFromEvidenceService() throws Exception {
        when(evidence.get(ID)).thenReturn(new EvidenceClient.EvidenceView(ID, "ORD-1", "Laptop", SHA, "SEALED",
                "inv-1", "2026-11-28T10:00:00Z", "2026-11-28T10:00:01Z"));
        mvc.perform(get("/api/v1/admissions/" + ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SEALED"));
    }
}
