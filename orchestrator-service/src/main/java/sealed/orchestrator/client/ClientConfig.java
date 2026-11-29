package sealed.orchestrator.client;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.oxm.jaxb.Jaxb2Marshaller;
import org.springframework.web.client.RestClient;
import org.springframework.ws.client.core.WebServiceTemplate;
import org.springframework.ws.transport.http.HttpUrlConnectionMessageSender;

import java.net.http.HttpClient;
import java.time.Duration;

/** The three downstream clients, each with explicit timeouts (section B5). URLs come from .env. */
@Configuration
public class ClientConfig {

    /** SOAP: connect 2 s, read 3 s. */
    @Bean
    public WebServiceTemplate courtWebServiceTemplate(@Value("${sealed.court.url}") String courtUrl) throws Exception {
        Jaxb2Marshaller marshaller = new Jaxb2Marshaller();
        marshaller.setPackagesToScan("sealed.court.ws");
        marshaller.afterPropertiesSet();

        HttpUrlConnectionMessageSender sender = new HttpUrlConnectionMessageSender();
        sender.setConnectionTimeout(Duration.ofSeconds(2));
        sender.setReadTimeout(Duration.ofSeconds(3));

        WebServiceTemplate template = new WebServiceTemplate(marshaller);
        template.setDefaultUri(courtUrl);
        template.setMessageSender(sender);
        return template;
    }

    /** REST: connect 2 s, read 3 s. The JDK client supports PATCH. */
    @Bean
    public RestClient evidenceRestClient(RestClient.Builder builder, @Value("${sealed.evidence.url}") String evidenceUrl) {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(3));
        return builder.baseUrl(evidenceUrl).requestFactory(factory).build();
    }

    /** gRPC channel (plaintext inside sealed-net). Deadlines are set on every call. */
    @Bean(destroyMethod = "shutdownNow")
    public ManagedChannel integrityChannel(@Value("${sealed.integrity.target}") String target) {
        return ManagedChannelBuilder.forTarget(target)
                .usePlaintext()
                .build();
    }
}
