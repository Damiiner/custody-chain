package sealed.court.config;

import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.oxm.jaxb.Jaxb2Marshaller;
import org.springframework.ws.config.annotation.EnableWs;
import org.springframework.ws.config.annotation.WsConfigurer;
import org.springframework.ws.server.EndpointInterceptor;
import org.springframework.ws.server.endpoint.adapter.method.MethodArgumentResolver;
import org.springframework.ws.server.endpoint.adapter.method.MethodReturnValueHandler;
import org.springframework.ws.soap.server.endpoint.interceptor.PayloadValidatingInterceptor;
import org.springframework.ws.transport.http.MessageDispatcherServlet;
import org.springframework.ws.wsdl.wsdl11.DefaultWsdl11Definition;
import org.springframework.xml.xsd.SimpleXsdSchema;
import org.springframework.xml.xsd.XsdSchema;

import java.time.Clock;
import java.util.List;

@EnableWs
@Configuration
public class WebServiceConfig implements WsConfigurer {

    public static final String NAMESPACE = "urn:sealed:court:v1";

    @Bean
    public ServletRegistrationBean<MessageDispatcherServlet> messageDispatcherServlet(ApplicationContext context) {
        MessageDispatcherServlet servlet = new MessageDispatcherServlet();
        servlet.setApplicationContext(context);
        servlet.setTransformWsdlLocations(true);
        return new ServletRegistrationBean<>(servlet, "/ws/*");
    }

    /** The contract written first, copied from contracts/court.xsd at build time. */
    @Bean
    public XsdSchema courtSchema() {
        return new SimpleXsdSchema(new ClassPathResource("court.xsd"));
    }

    /** WSDL generated from the XSD and served at /ws/court.wsdl. */
    @Bean(name = "court")
    public DefaultWsdl11Definition court(XsdSchema courtSchema) {
        DefaultWsdl11Definition wsdl = new DefaultWsdl11Definition();
        wsdl.setPortTypeName("CourtPort");
        wsdl.setLocationUri("/ws");
        wsdl.setTargetNamespace(NAMESPACE);
        wsdl.setSchema(courtSchema);
        return wsdl;
    }

    @Bean
    public Jaxb2Marshaller faultMarshaller() {
        Jaxb2Marshaller marshaller = new Jaxb2Marshaller();
        marshaller.setPackagesToScan("sealed.court.ws");
        return marshaller;
    }

    /** Requests that break the XSD are refused with a client fault before reaching the endpoint. */
    @Override
    public void addInterceptors(List<EndpointInterceptor> interceptors) {
        PayloadValidatingInterceptor validator = new PayloadValidatingInterceptor();
        validator.setXsdSchema(courtSchema());
        validator.setValidateRequest(true);
        validator.setValidateResponse(false);
        interceptors.add(validator);
    }

    /** No custom argument resolvers: the defaults (JAXB payloads) are enough. */
    @Override
    public void addArgumentResolvers(List<MethodArgumentResolver> argumentResolvers) {
    }

    /** No custom return value handlers: the defaults (JAXB payloads) are enough. */
    @Override
    public void addReturnValueHandlers(List<MethodReturnValueHandler> returnValueHandlers) {
    }

    @Bean
    public Clock clock() {
        return Clock.systemDefaultZone();
    }
}
