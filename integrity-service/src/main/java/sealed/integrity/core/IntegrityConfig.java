package sealed.integrity.core;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import sealed.integrity.streaming.AuditLog;
import sealed.integrity.streaming.EvidenceStorage;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Wiring of integrity-service. Everything lives on the integrity-data volume:
 * files/ holds the stored evidence files, audit/audit-trail.tsv the append-only audit trail.
 */
@Configuration
public class IntegrityConfig {

    @Bean
    public EvidenceStorage evidenceStorage(@Value("${sealed.integrity.data-dir}") String dataDir,
                                           @Value("${sealed.integrity.max-file-bytes}") long maxFileBytes) throws IOException {
        return new EvidenceStorage(Path.of(dataDir, "files"), maxFileBytes);
    }

    @Bean
    public AuditLog auditLog(@Value("${sealed.integrity.data-dir}") String dataDir) throws IOException {
        return new AuditLog(Path.of(dataDir, "audit", "audit-trail.tsv"));
    }

    @Bean
    public VerifyHashService verifyHashService(EvidenceStorage storage, AuditLog auditLog) {
        return new VerifyHashService(storage, auditLog);
    }

    @Bean
    public IntegrityGrpcService integrityGrpcService(VerifyHashService verifyHashService,
                                                     ObjectProvider<StreamingRpcs> streaming) {
        return new IntegrityGrpcService(verifyHashService, streaming.getIfAvailable());
    }

    @Bean
    public GrpcServerRunner grpcServerRunner(@Value("${sealed.integrity.grpc-port}") int port,
                                             IntegrityGrpcService integrityGrpcService) {
        return new GrpcServerRunner(port, integrityGrpcService);
    }
}
