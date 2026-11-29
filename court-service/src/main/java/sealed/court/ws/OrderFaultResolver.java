package sealed.court.ws;

import org.springframework.core.Ordered;
import org.springframework.oxm.jaxb.Jaxb2Marshaller;
import org.springframework.stereotype.Component;
import org.springframework.ws.context.MessageContext;
import org.springframework.ws.server.EndpointExceptionResolver;
import org.springframework.ws.soap.SoapBody;
import org.springframework.ws.soap.SoapFault;
import org.springframework.ws.soap.SoapFaultDetail;
import org.springframework.ws.soap.SoapMessage;
import sealed.court.service.OrderFaultException;

import java.util.Locale;

/**
 * Turns OrderNotFound / OrderExpired / OrderRevoked into a SOAP client Fault whose
 * faultstring starts with the fault name and whose detail holds an OrderFaultDetail element.
 */
@Component
public class OrderFaultResolver implements EndpointExceptionResolver, Ordered {

    private final Jaxb2Marshaller marshaller;

    public OrderFaultResolver(Jaxb2Marshaller faultMarshaller) {
        this.marshaller = faultMarshaller;
    }

    @Override
    public boolean resolveException(MessageContext messageContext, Object endpoint, Exception ex) {
        if (!(ex instanceof OrderFaultException fault)) {
            return false;
        }
        SoapBody body = ((SoapMessage) messageContext.getResponse()).getSoapBody();
        SoapFault soapFault = body.addClientOrSenderFault(fault.faultName() + ": " + fault.getMessage(), Locale.ENGLISH);
        SoapFaultDetail detail = soapFault.addFaultDetail();

        OrderFaultDetail payload = new OrderFaultDetail();
        payload.setCode(FaultCode.valueOf(fault.faultCode()));
        payload.setOrderId(fault.getOrderId());
        payload.setMessage(fault.getMessage());
        marshaller.marshal(payload, detail.getResult());
        return true;
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
