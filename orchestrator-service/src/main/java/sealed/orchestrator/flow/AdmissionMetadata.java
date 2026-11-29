package sealed.orchestrator.flow;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** The "metadata" part of POST /api/v1/admissions. */
public record AdmissionMetadata(String orderId, String description, String declaredSha256) {

    private static final Pattern SHA256_HEX = Pattern.compile("^[a-fA-F0-9]{64}$");

    /** @return the list of problems, empty when the metadata is valid */
    public List<String> problems() {
        List<String> problems = new ArrayList<>();
        if (orderId == null || orderId.isBlank() || orderId.length() > 64) {
            problems.add("orderId is required (at most 64 characters)");
        }
        if (description == null || description.isBlank() || description.length() > 1000) {
            problems.add("description is required (at most 1000 characters)");
        }
        if (declaredSha256 == null || !SHA256_HEX.matcher(declaredSha256).matches()) {
            problems.add("declaredSha256 must be 64 hexadecimal characters");
        }
        return problems;
    }

    public String normalizedSha256() {
        return declaredSha256.toLowerCase();
    }
}
