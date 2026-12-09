package app.resourcehub.runtime.web;

import app.resourcehub.shared.api.structs.ResponseWrapper;
import app.resourcehub.shared.business.structs.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice
public class RuntimeExceptionAdvice {

    private static final Logger LOG = LoggerFactory.getLogger(RuntimeExceptionAdvice.class);

    private final GatewayExecutionSupport gateway;

    public RuntimeExceptionAdvice(GatewayExecutionSupport gateway) {
        this.gateway = gateway;
    }

    @ExceptionHandler({
        HttpMessageNotReadableException.class,
        MethodArgumentTypeMismatchException.class,
        MissingServletRequestParameterException.class
    })
    public ResponseEntity<ResponseWrapper<Void>> handleMalformedRequest(
        Exception ex,
        HttpServletRequest request
    ) {
        return gateway.translateError(request, ErrorCode.MALFORMED_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ResponseWrapper<Void>> handleUnexpected(
        Exception ex,
        HttpServletRequest request
    ) {
        LOG.error("Error no controlado en {} {}", request.getMethod(), request.getRequestURI(), ex);
        return gateway.translateError(request, ErrorCode.INTERNAL_ERROR, "Unexpected internal error");
    }
}
