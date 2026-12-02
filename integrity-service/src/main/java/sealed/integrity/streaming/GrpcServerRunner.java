package sealed.integrity.streaming;

import io.grpc.BindableService;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.protobuf.services.ProtoReflectionService;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Starts the gRPC server (port 9090 by default) with every BindableService bean and server reflection,
 * so that "grpcurl -plaintext localhost:9090 list" works. Stops it gracefully on shutdown.
 */
@Component
public class GrpcServerRunner implements SmartLifecycle {

    private final Server server;
    private boolean running;

    public GrpcServerRunner(@Value("${integrity.grpc.port:9090}") int port,
                            ObjectProvider<BindableService> services) {
        ServerBuilder<?> builder = ServerBuilder.forPort(port);
        services.orderedStream().forEach(builder::addService);
        builder.addService(ProtoReflectionService.newInstance());
        this.server = builder.build();
    }

    @Override
    public void start() {
        try {
            server.start();
            running = true;
        } catch (IOException e) {
            throw new IllegalStateException("cannot start the gRPC server", e);
        }
    }

    @Override
    public void stop() {
        server.shutdown();
        try {
            if (!server.awaitTermination(5, TimeUnit.SECONDS)) {
                server.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            server.shutdownNow();
        }
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
