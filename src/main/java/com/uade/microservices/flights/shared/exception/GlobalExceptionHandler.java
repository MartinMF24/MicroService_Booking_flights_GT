package com.uade.microservices.flights.shared.exception;

import com.uade.microservices.flights.shared.response.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiResponse<Void>> handleIllegalArgumentException(
            IllegalArgumentException ex,
            HttpServletRequest request
    ) {
        log.warn("Argumento inválido: {}", ex.getMessage());
        String detail = ex.getMessage() != null ? ex.getMessage() : "Argumento de petición inválido.";
        return buildProblemResponse(HttpStatus.BAD_REQUEST, detail, request);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethodArgumentTypeMismatchException(
            MethodArgumentTypeMismatchException ex,
            HttpServletRequest request
    ) {
        log.warn("Tipo de parámetro inválido en la petición: {}", ex.getMessage());
        return buildProblemResponse(HttpStatus.BAD_REQUEST, "Parámetro de petición inválido.", request);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleHttpRequestMethodNotSupportedException(
            HttpRequestMethodNotSupportedException ex,
            HttpServletRequest request
    ) {
        log.warn("Método HTTP no soportado: {}", ex.getMethod());
        return buildProblemResponse(HttpStatus.METHOD_NOT_ALLOWED, "Método HTTP no permitido para este endpoint.", request);
    }

    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
    public ResponseEntity<ApiResponse<Void>> handleNotFoundExceptions(
            Exception ex,
            HttpServletRequest request
    ) {
        log.warn("Recurso o ruta no encontrada: {}", ex.getMessage());
        return buildProblemResponse(HttpStatus.NOT_FOUND, "El recurso o endpoint solicitado no existe.", request);
    }

    @ExceptionHandler(CannotCreateTransactionException.class)
    public ResponseEntity<ApiResponse<Void>> handleCannotCreateTransactionException(
            CannotCreateTransactionException ex,
            HttpServletRequest request
    ) {
        log.error("Fallo de conexión con la base de datos (Supabase): {}", ex.getMessage(), ex);
        String mensaje = "Error de conexión con la base de datos (Supabase): no se pudo abrir la transacción. "
                + "Verifique si el puerto del pooler (6543/5432) está accesible en su red, si el proyecto está activo y las credenciales configuradas.";
        return buildProblemResponse(HttpStatus.SERVICE_UNAVAILABLE, mensaje, request);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiResponse<Void>> handleDataIntegrityViolationException(
            DataIntegrityViolationException ex,
            HttpServletRequest request
    ) {
        log.error("Violación de integridad de datos en la base de datos: {}", ex.getMessage(), ex);
        return buildProblemResponse(
                HttpStatus.CONFLICT,
                "Error de integridad de datos al procesar la operación en la base de datos.",
                request
        );
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<ApiResponse<Void>> handleIllegalStateException(
            IllegalStateException ex,
            HttpServletRequest request
    ) {
        log.warn("Estado inválido en ejecución de proceso: {}", ex.getMessage());
        String detail = ex.getMessage() != null ? ex.getMessage() : "Estado inválido para procesar la operación.";
        return buildProblemResponse(HttpStatus.UNPROCESSABLE_ENTITY, detail, request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleGenericException(
            Exception ex,
            HttpServletRequest request
    ) {
        log.error("Error no controlado en el microservicio: {}", ex.getMessage(), ex);
        return buildProblemResponse(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "Ha ocurrido un error interno en el microservicio.",
                request
        );
    }

    private ResponseEntity<ApiResponse<Void>> buildProblemResponse(
            HttpStatus status,
            String detail,
            HttpServletRequest request
    ) {
        String instance = request != null && request.getRequestURI() != null
                ? request.getRequestURI()
                : "/api/microservicios/sync-flights";
        return ResponseEntity
                .status(status)
                .body(ApiResponse.problem(status.value(), status.getReasonPhrase(), detail, instance));
    }
}
