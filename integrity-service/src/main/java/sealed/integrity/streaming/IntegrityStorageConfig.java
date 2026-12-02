package sealed.integrity.streaming;

import java.io.IOException;
import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Storage beans. The directories live on the integrity-data volume (mounted at /data in Compose);
 * the container user must be able to write there.
 */
@Configuration
public class IntegrityStorageConfig {

    @Bean
    EvidenceStorage evidenceStorage(@Value("${integrity.storage.dir:/data/files}") String dir,
                                    @Value("${integrity.storage.max-bytes:104857600}") long maxBytes) throws IOException {
        return new EvidenceStorage(Path.of(dir), maxBytes);
    }

    @Bean
    AuditLog auditLog(@Value("${integrity.audit.file:/data/audit/audit.log}") String file) throws IOException {
        return new AuditLog(Path.of(file));
    }
}
