package sealed.ledger.messaging;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.dao.DataAccessResourceFailureException;
import sealed.ledger.service.InvalidEventException;
import sealed.ledger.service.LedgerService;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LedgerEventListenerTest {

    private final LedgerService ledger = mock(LedgerService.class);
    private final LedgerEventListener listener = new LedgerEventListener(ledger);

    private static Message message(String body) {
        return new Message(body.getBytes(StandardCharsets.UTF_8), new MessageProperties());
    }

    @Test
    void bodyIsPassedAsRawUtf8Text() {
        listener.onEvent(message("{\"eventId\":\"x\",\"payload\":{\"holder\":\"Zoé\"}}"));
        verify(ledger).append("{\"eventId\":\"x\",\"payload\":{\"holder\":\"Zoé\"}}");
    }

    @Test
    void invalidEventIsAcknowledgedNotRetried() {
        when(ledger.append(anyString())).thenThrow(new InvalidEventException("eventId is missing"));
        assertThatCode(() -> listener.onEvent(message("{}"))).doesNotThrowAnyException();
    }

    @Test
    void databaseFailurePropagatesSoTheMessageIsRetriedThenRequeued() {
        when(ledger.append(anyString())).thenThrow(new DataAccessResourceFailureException("ledger-db down"));
        assertThatThrownBy(() -> listener.onEvent(message("{}"))).isInstanceOf(DataAccessResourceFailureException.class);
    }
}
