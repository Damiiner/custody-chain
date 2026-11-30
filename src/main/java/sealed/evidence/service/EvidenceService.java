package sealed.evidence.service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sealed.evidence.config.RabbitConfig;
import sealed.evidence.domain.*;
import sealed.evidence.dto.CreateEvidenceRequest;
import sealed.evidence.dto.TransferRequest;
import sealed.evidence.dto.UpdateEvidenceRequest;
import sealed.evidence.events.EventPublisher;

@Service
public class EvidenceService {

    private static final Logger log = LoggerFactory.getLogger(EvidenceService.class);

    private final EvidenceRepository evidenceRepo;
    private final CustodyTransferRepository transferRepo;
    private final EventPublisher publisher;

    public EvidenceService(EvidenceRepository evidenceRepo, CustodyTransferRepository transferRepo,
                           EventPublisher publisher) {
        this.evidenceRepo = evidenceRepo;
        this.transferRepo = transferRepo;
        this.publisher = publisher;
    }

    @Transactional
    public Evidence create(CreateEvidenceRequest req, String investigatorId) {
        Evidence e = new Evidence(req.orderId(), req.description(), req.declaredSha256().toLowerCase(), investigatorId);
        return evidenceRepo.save(e);
    }

    @Transactional(readOnly = true)
    public List<Evidence> list(EvidenceStatus status) {
        return status == null ? evidenceRepo.findAll() : evidenceRepo.findByStatus(status);
    }

    @Transactional(readOnly = true)
    public Evidence get(UUID id) {
        return evidenceRepo.findById(id).orElseThrow(() -> new NotFoundException("Evidence " + id + " not found"));
    }

    /** PATCH : seulement tant que PENDING ; le seul statut autorisé est REJECTED. */
    @Transactional
    public Evidence update(UUID id, UpdateEvidenceRequest req) {
        Evidence e = get(id);
        if (req.description() == null && req.status() == null) {
            throw new BadRequestException("Provide a description and/or status=REJECTED");
        }
        if (req.status() != null && req.status() != EvidenceStatus.REJECTED) {
            throw new BadRequestException("Only status REJECTED can be set through PATCH");
        }
        if (e.getStatus() != EvidenceStatus.PENDING) {
            throw new ConflictException("Evidence is " + e.getStatus() + ": only PENDING items can be modified");
        }
        if (req.description() != null) e.setDescription(req.description());
        if (req.status() != null) e.setStatus(EvidenceStatus.REJECTED);
        return evidenceRepo.save(e);
    }

    @Transactional
    public void delete(UUID id) {
        Evidence e = get(id);
        if (e.getStatus() != EvidenceStatus.PENDING) {
            throw new ConflictException("Evidence is " + e.getStatus() + ": only PENDING items can be deleted");
        }
        evidenceRepo.delete(e);
    }

    /**
     * Transfert de garde. L'événement custody.transferred est publié DANS la transaction,
     * avec confirmation du broker : si le broker ne confirme pas, BrokerUnavailableException
     * (RuntimeException) provoque le rollback => pas de transfert sans événement pour le ledger.
     */
    @Transactional
    public CustodyTransfer transfer(UUID evidenceId, TransferRequest req) {
        Evidence e = get(evidenceId);
        if (e.getStatus() != EvidenceStatus.SEALED) {
            throw new ConflictException("Transfers are accepted only on SEALED evidence (status is " + e.getStatus() + ")");
        }
        if (!e.getCurrentHolder().equals(req.fromHolder())) {
            throw new ConflictException("Transfer must start from the current holder: " + e.getCurrentHolder());
        }
        if (req.fromHolder().equals(req.toHolder())) {
            throw new ConflictException("Source and destination holders are identical");
        }

        CustodyTransfer t = transferRepo.saveAndFlush(new CustodyTransfer(e, req.fromHolder(), req.toHolder(), req.reason()));
        e.setCurrentHolder(req.toHolder());
        evidenceRepo.save(e);

        Map<String, Object> payload = new HashMap<>();
        payload.put("transferId", String.valueOf(t.getId()));
        payload.put("from", req.fromHolder());
        payload.put("to", req.toHolder());
        payload.put("reason", req.reason());
        publisher.publish(RabbitConfig.CUSTODY_TRANSFERRED, e.getId(), payload);
        return t;
    }

    @Transactional(readOnly = true)
    public List<CustodyTransfer> transfers(UUID evidenceId) {
        get(evidenceId);
        return transferRepo.findByEvidenceIdOrderByOccurredAtAsc(evidenceId);
    }

    /** Appelé par le listener : PENDING -> SEALED ; tout autre état est ignoré (idempotent). */
    @Transactional
    public void sealIfPending(UUID evidenceId) {
        evidenceRepo.findById(evidenceId).ifPresentOrElse(e -> {
            if (e.getStatus() == EvidenceStatus.PENDING) {
                e.setStatus(EvidenceStatus.SEALED);
                evidenceRepo.save(e);
                log.info("Evidence {} is now SEALED", evidenceId);
            } else {
                log.info("Evidence {} is {}: event ignored", evidenceId, e.getStatus());
            }
        }, () -> log.warn("admission.completed for unknown evidence {}: ignored", evidenceId));
    }
}
