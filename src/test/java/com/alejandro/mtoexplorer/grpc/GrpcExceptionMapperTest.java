package com.alejandro.mtoexplorer.grpc;

import com.alejandro.mtoexplorer.kp.InvalidKpException;
import com.alejandro.mtoexplorer.kp.Kp;
import com.alejandro.mtoexplorer.service.exception.ResourceNotFoundException;
import io.grpc.Status;
import io.quarkus.security.AuthenticationFailedException;
import io.quarkus.security.ForbiddenException;
import io.quarkus.security.UnauthorizedException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Qué {@link Status} sale de cada excepción. JUnit a secas: no necesita Quarkus. */
class GrpcExceptionMapperTest {

    @Test
    void businessExceptionsHaveTheirOwnCode() {
        assertEquals(Status.Code.NOT_FOUND,
                GrpcExceptionMapper.toStatus(new ResourceNotFoundException("el paquete", "EP9")).getCode());
        InvalidKpException invalidKp = assertThrows(InvalidKpException.class, () -> Kp.parse("12+ABC"));
        assertEquals(Status.Code.INVALID_ARGUMENT, GrpcExceptionMapper.toStatus(invalidKp).getCode());
    }

    @Test
    void aStatusExceptionKeepsItsStatus() {
        Status status = Status.FAILED_PRECONDITION.withDescription("ya importando");
        assertEquals(status, GrpcExceptionMapper.toStatus(status.asRuntimeException()));
        assertEquals(status, GrpcExceptionMapper.toStatus(status.asException()));
    }

    /** Fase 8: no son errores del servidor, y el motivo por el que un token no vale no se cuenta. */
    @Test
    void securityExceptionsAreNotInternal() {
        assertEquals(Status.Code.UNAUTHENTICATED,
                GrpcExceptionMapper.toStatus(new UnauthorizedException()).getCode());
        assertEquals(Status.Code.PERMISSION_DENIED,
                GrpcExceptionMapper.toStatus(new ForbiddenException()).getCode());
        Status badToken = GrpcExceptionMapper.toStatus(new AuthenticationFailedException("firma no válida"));
        assertEquals(Status.Code.UNAUTHENTICATED, badToken.getCode());
        assertEquals("El token no es válido o ha caducado", badToken.getDescription());
    }

    @Test
    void anythingElseIsInternalWithoutDetails() {
        Status status = GrpcExceptionMapper.toStatus(new IllegalStateException("contraseña=1234"));
        assertEquals(Status.Code.INTERNAL, status.getCode());
        assertEquals("Ha ocurrido un error inesperado", status.getDescription());
    }
}
