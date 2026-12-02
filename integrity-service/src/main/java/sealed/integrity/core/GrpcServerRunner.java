package sealed.integrity.core;

import io.grpc.BindableService;
import io.grpc.Grpc;
import io.grpc.InsecureServerCredentials;
import io.grpc.Server;
import io.grpc.health.v1.HealthCheckResponse.ServingStatus;
import io.grpc.protobuf.services.HealthStatusManager;
import io.grpc.protobuf.services.ProtoReflectionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import sealed.integrity.v1.IntegrityServiceGrpc;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.concurrent.TimeUnit;

/**
 * Starts and stops the gRPC server with the Spring context (port 9090 in Compose).
 *
 * Besides IntegrityService it exposes server reflection (so grpcurl can
 * list and describe the services without the .proto file) and the standard grpc.health.v1 service.
 * Plaintext is acceptable inside sealed-net; TLS is a documented limit.
 */
public class GrpcServerRunner implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(GrpcServerRunner.class);
    /** A chunk is 64 KB; 1 MB leaves room for the protobuf envelope and refuses absurd messages. */
    static final int MAX_INBOUND_MESSAGE_BYTES = 1024 * 1024;

    private final int port;
    private final BindableService integrityService;
    private final HealthStatusManager health = new HealthStatusManager();
    private volatile Server server;

    public GrpcServerRunner(int port, BindableService integrityService) {
        this.port = port;
        this.integrityService = integrityService;
    }

    @Override
    public void start() {
        try {
            server = Grpc.newServerBuilderForPort(port, InsecureServerCredentials.create())
                    .addService(integrityService)
                    .addService(ProtoReflectionService.newInstance())
                    .addService(health.getHealthService())
                    .maxInboundMessageSize(MAX_INBOUND_MESSAGE_BYTES)
                    .build()
                    .start();
        } catch (IOException e) {
            throw new UncheckedIOException("cannot start the gRPC server on port " + port, e);
        }
        health.setStatus("", ServingStatus.SERVING);
        health.setStatus(IntegrityServiceGrpc.SERVICE_NAME, ServingStatus.SERVING);
        log.info("gRPC server started on port {}", server.getPort());
    }

    @Override
    public void stop() {
        Server running = server;
        if (running == null) {
            return;
        }
        health.enterTerminalState();
        running.shutdown();
        try {
            if (!running.awaitTermination(5, TimeUnit.SECONDS)) {
                running.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            running.shutdownNow();
        }
        server = null;
        log.info("gRPC server stopped");
    }

    @Override
    public boolean isRunning() {
        return server != null && !server.isShutdown();
    }

    /** The bound port (useful when configured with 0 in tests). */
    public int getPort() {
        return server == null ? -1 : server.getPort();
    }
}
