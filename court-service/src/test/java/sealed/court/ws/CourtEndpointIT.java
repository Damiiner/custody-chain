package sealed.court.ws;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.oxm.jaxb.Jaxb2Marshaller;
import org.springframework.test.context.TestPropertySource;
import org.springframework.ws.client.core.WebServiceTemplate;
import org.springframework.ws.soap.SoapFaultDetail;
import org.springframework.ws.soap.client.SoapFaultClientException;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:courtdb;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
class CourtEndpointIT {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    private Jaxb2Marshaller marshaller;
    private WebServiceTemplate soapClient;

    @BeforeEach
    void setUp() throws Exception {
        marshaller = new Jaxb2Marshaller();
        marshaller.setPackagesToScan("sealed.court.ws");
        marshaller.afterPropertiesSet();

        soapClient = new WebServiceTemplate(marshaller);
        soapClient.setDefaultUri("http://localhost:" + port + "/ws");
    }

    @Test
    void wsdlIsServedAndExposesThreeOperations() {
        ResponseEntity<String> wsdl = restTemplate.getForEntity("http://localhost:" + port + "/ws/court.wsdl", String.class);

        assertThat(wsdl.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(wsdl.getBody())
                .contains("CourtPort")
                .contains("IssueSeizureOrder")
                .contains("ValidateSeizureOrder")
                .contains("RevokeSeizureOrder");
    }

    @Test
    void issueAndValidateActiveOrderSucceeds() {
        LocalDate today = LocalDate.now();
        SeizureOrder issued = issueOrder("Judge Martin", "CASE-2026-01", today.minusDays(1), today.plusDays(10));

        assertThat(issued.getOrderId()).startsWith("ORD-");
        assertThat(issued.getStatus()).isEqualTo(OrderStatus.ACTIVE);

        ValidateSeizureOrderRequest validateReq = new ValidateSeizureOrderRequest();
        validateReq.setOrderId(issued.getOrderId());
        ValidateSeizureOrderResponse validated =
                (ValidateSeizureOrderResponse) soapClient.marshalSendAndReceive(validateReq);

        assertThat(validated.isValid()).isTrue();
        assertThat(validated.getOrder().getOrderId()).isEqualTo(issued.getOrderId());
        assertThat(validated.getOrder().getCaseNumber()).isEqualTo("CASE-2026-01");
    }

    @Test
    void unknownOrderReturnsOrderNotFoundFaultWithDetail() {
        ValidateSeizureOrderRequest req = new ValidateSeizureOrderRequest();
        req.setOrderId("ORD-UNKNOWN99");

        assertThatThrownBy(() -> soapClient.marshalSendAndReceive(req))
                .isInstanceOf(SoapFaultClientException.class)
                .satisfies(ex -> {
                    SoapFaultClientException fault = (SoapFaultClientException) ex;
                    assertThat(fault.getFaultStringOrReason()).startsWith("OrderNotFoundFault");
                    OrderFaultDetail detail = extractDetail(fault);
                    assertThat(detail.getCode()).isEqualTo(FaultCode.ORDER_NOT_FOUND);
                    assertThat(detail.getOrderId()).isEqualTo("ORD-UNKNOWN99");
                });
    }

    @Test
    void expiredOrderReturnsOrderExpiredFaultWithDetail() {
        LocalDate today = LocalDate.now();
        SeizureOrder expired = issueOrder("Judge Karim", "CASE-2026-02", today.minusDays(15), today.minusDays(2));

        ValidateSeizureOrderRequest req = new ValidateSeizureOrderRequest();
        req.setOrderId(expired.getOrderId());

        assertThatThrownBy(() -> soapClient.marshalSendAndReceive(req))
                .isInstanceOf(SoapFaultClientException.class)
                .satisfies(ex -> {
                    SoapFaultClientException fault = (SoapFaultClientException) ex;
                    assertThat(fault.getFaultStringOrReason()).startsWith("OrderExpiredFault");
                    OrderFaultDetail detail = extractDetail(fault);
                    assertThat(detail.getCode()).isEqualTo(FaultCode.ORDER_EXPIRED);
                    assertThat(detail.getOrderId()).isEqualTo(expired.getOrderId());
                });
    }

    @Test
    void revokedOrderReturnsOrderRevokedFaultWithDetail() {
        LocalDate today = LocalDate.now();
        SeizureOrder order = issueOrder("Judge Nadia", "CASE-2026-03", today.minusDays(1), today.plusDays(15));

        RevokeSeizureOrderRequest revokeReq = new RevokeSeizureOrderRequest();
        revokeReq.setOrderId(order.getOrderId());
        revokeReq.setReason("warrant quashed on appeal");
        RevokeSeizureOrderResponse revoked =
                (RevokeSeizureOrderResponse) soapClient.marshalSendAndReceive(revokeReq);
        assertThat(revoked.getOrder().getStatus()).isEqualTo(OrderStatus.REVOKED);

        ValidateSeizureOrderRequest validateReq = new ValidateSeizureOrderRequest();
        validateReq.setOrderId(order.getOrderId());

        assertThatThrownBy(() -> soapClient.marshalSendAndReceive(validateReq))
                .isInstanceOf(SoapFaultClientException.class)
                .satisfies(ex -> {
                    SoapFaultClientException fault = (SoapFaultClientException) ex;
                    assertThat(fault.getFaultStringOrReason()).startsWith("OrderRevokedFault");
                    OrderFaultDetail detail = extractDetail(fault);
                    assertThat(detail.getCode()).isEqualTo(FaultCode.ORDER_REVOKED);
                    assertThat(detail.getOrderId()).isEqualTo(order.getOrderId());
                });
    }

    @Test
    void invalidXmlPayloadIsRejectedByXsdValidator() {
        String badSoap = """
                <soapenv:Envelope xmlns:soapenv="http://schemas.xmlsoap.org/soap/envelope/" xmlns:court="urn:sealed:court:v1">
                  <soapenv:Body>
                    <court:ValidateSeizureOrderRequest>
                      <court:orderId></court:orderId>
                    </court:ValidateSeizureOrderRequest>
                  </soapenv:Body>
                </soapenv:Envelope>
                """;
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.TEXT_XML);

        ResponseEntity<String> response = restTemplate.postForEntity(
                "http://localhost:" + port + "/ws",
                new HttpEntity<>(badSoap, headers),
                String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody()).contains("Fault").contains("Validation error");
    }

    private SeizureOrder issueOrder(String issuer, String caseNumber, LocalDate validFrom, LocalDate validUntil) {
        IssueSeizureOrderRequest req = new IssueSeizureOrderRequest();
        req.setIssuer(issuer);
        req.setCaseNumber(caseNumber);
        req.setValidFrom(XmlDates.toXml(validFrom));
        req.setValidUntil(XmlDates.toXml(validUntil));
        IssueSeizureOrderResponse response =
                (IssueSeizureOrderResponse) soapClient.marshalSendAndReceive(req);
        return response.getOrder();
    }

    private OrderFaultDetail extractDetail(SoapFaultClientException fault) {
        SoapFaultDetail detail = fault.getSoapFault().getFaultDetail();
        assertThat(detail).isNotNull();
        return (OrderFaultDetail) marshaller.unmarshal(detail.getDetailEntries().next().getSource());
    }
}
