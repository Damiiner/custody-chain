package sealed.integrity.core;

import io.grpc.Context;
import io.grpc.Deadline;
import io.grpc.Status;
import io.grpc.StatusException;
import io.grpc.StatusRuntimeException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.NoSuchFileException;

/**
 * One place that turns Java exceptions into the gRPC status codes of the contract
 * (see the header of contracts/integrity.proto). Shared by the core and the streaming package.
 */
public final class GrpcErrors {

    private GrpcErrors() {
    }

    public static Status toStatus(Throwable error) {
        if (error instanceof StatusRuntimeException sre) {
            return sre.getStatus();
        }
        if (error instanceof StatusException se) {
            return se.getStatus();
        }
        if (error instanceof IllegalArgumentException) {
            return Status.INVALID_ARGUMENT.withDescription(error.getMessage());
        }
        if (error instanceof FileAlreadyExistsException) {
            return Status.ALREADY_EXISTS.withDescription("evidence already uploaded: " + error.getMessage());
        }
        if (error instanceof NoSuchFileException) {
            return Status.NOT_FOUND.withDescription("no stored file: " + error.getMessage());
        }
        if (error instanceof IOException || error instanceof UncheckedIOException) {
            // storage problem (volume full, I/O error): transient from the client's point of view
            return Status.UNAVAILABLE.withDescription("storage unavailable").withCause(error);
        }
        return Status.INTERNAL.withDescription("internal error").withCause(error);
    }

    public static StatusRuntimeException toException(Throwable error) {
        return toStatus(error).asRuntimeException();
    }

    /**
     * Status to answer when the call is already cancelled before any work is done, or null if the call
     * is still alive. An expired client deadline gives DEADLINE_EXCEEDED.
     */
    public static Status cancelledCall(Context context) {
        if (!context.isCancelled()) {
            return null;
        }
        Deadline deadline = context.getDeadline();
        if (deadline != null && deadline.isExpired()) {
            return Status.DEADLINE_EXCEEDED.withDescription("client deadline expired");
        }
        return Status.CANCELLED.withDescription("call cancelled by the client");
    }
}
