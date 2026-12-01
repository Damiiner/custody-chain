package sealed.evidence.web;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import sealed.evidence.domain.CustodyTransfer;
import sealed.evidence.domain.Evidence;
import sealed.evidence.domain.EvidenceStatus;
import sealed.evidence.dto.*;
import sealed.evidence.service.EvidenceService;

@RestController
@RequestMapping("/api/v1/evidence")
@Tag(name = "Evidence", description = "Pièces à conviction et transferts de garde")
public class EvidenceController {

    private final EvidenceService service;

    public EvidenceController(EvidenceService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<EvidenceResponse> create(@Valid @RequestBody CreateEvidenceRequest req,
                                                   @RequestHeader("X-Investigator-Id") String investigatorId) {
        Evidence e = service.create(req, investigatorId);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}").buildAndExpand(e.getId()).toUri();
        return ResponseEntity.created(location).body(EvidenceResponse.from(e));
    }

    @GetMapping
    public List<EvidenceResponse> list(@RequestParam(required = false) EvidenceStatus status) {
        return service.list(status).stream().map(EvidenceResponse::from).toList();
    }

    @GetMapping("/{id}")
    public EvidenceResponse get(@PathVariable UUID id) {
        return EvidenceResponse.from(service.get(id));
    }

    @PatchMapping("/{id}")
    public EvidenceResponse update(@PathVariable UUID id, @Valid @RequestBody UpdateEvidenceRequest req) {
        return EvidenceResponse.from(service.update(id, req));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/transfers")
    public ResponseEntity<TransferResponse> transfer(@PathVariable UUID id, @Valid @RequestBody TransferRequest req) {
        CustodyTransfer t = service.transfer(id, req);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest().build().toUri();
        return ResponseEntity.created(location).body(TransferResponse.from(t));
    }

    @GetMapping("/{id}/transfers")
    public List<TransferResponse> transfers(@PathVariable UUID id) {
        return service.transfers(id).stream().map(TransferResponse::from).toList();
    }
}
