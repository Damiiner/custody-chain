package sealed.ledger.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sealed.ledger.chain.VerificationResult;
import sealed.ledger.service.EntryNotFoundException;
import sealed.ledger.service.LedgerService;

import java.util.List;

/** Read-only REST API of the ledger; entries are only written by the AMQP consumer. */
@RestController
@RequestMapping("/api/v1/ledger")
public class LedgerController {

    private final LedgerService ledgerService;

    public LedgerController(LedgerService ledgerService) {
        this.ledgerService = ledgerService;
    }

    /** Every entry in chain order, or only those of one evidence item. */
    @GetMapping("/entries")
    public List<LedgerEntryResponse> entries(@RequestParam(required = false) String evidenceId) {
        return ledgerService.entries(evidenceId).stream().map(LedgerEntryResponse::of).toList();
    }

    @GetMapping("/entries/{index}")
    public LedgerEntryResponse entry(@PathVariable long index) {
        return LedgerEntryResponse.of(ledgerService.entry(index));
    }

    /**
     * Recomputes the whole chain. Always 200: the body says whether the chain is intact and, if not,
     * the index of the first broken entry.
     */
    @GetMapping("/verify")
    public VerificationResult verify() {
        return ledgerService.verify();
    }

    @ExceptionHandler(EntryNotFoundException.class)
    public ProblemDetail notFound(EntryNotFoundException e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
        problem.setTitle("Ledger entry not found");
        return problem;
    }
}
