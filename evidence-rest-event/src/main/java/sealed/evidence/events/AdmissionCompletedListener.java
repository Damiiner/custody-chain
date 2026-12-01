package sealed.evidence.events;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import sealed.evidence.config.RabbitConfig;
import sealed.evidence.service.EvidenceService;

/** Chorégraphie : réagit à admission.completed sans que l'orchestrateur le sache. */
@Component
public class AdmissionCompletedListener {

    private static final Logger log = LoggerFactory.getLogger(AdmissionCompletedListener.class);
    private final EvidenceService service;

    public AdmissionCompletedListener(EvidenceService service) {
        this.service = service;
    }

    @RabbitListener(queues = RabbitConfig.EVIDENCE_QUEUE)
    public void onAdmissionCompleted(EventMessage event) {
        log.info("Received {} for evidence {}", event.type(), event.evidenceId());
        service.sealIfPending(event.evidenceId());   // idempotent : un doublon est sans effet
    }
}
