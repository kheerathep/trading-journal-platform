package com.tradingjournal.platform.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tradingjournal.platform.common.exception.ApiErrorResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Enforces a hard maximum request body size across JSON and other raw payloads,
 * checking both Content-Length and streamed (chunked) bodies.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestBodySizeLimitFilter extends OncePerRequestFilter {

    private final long maxBodyBytes;
    private final ObjectMapper objectMapper;

    public RequestBodySizeLimitFilter(
        @Value("${app.http.max-request-body-bytes:1048576}") long maxBodyBytes,
        ObjectMapper objectMapper
    ) {
        this.maxBodyBytes = maxBodyBytes;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(
        HttpServletRequest request,
        HttpServletResponse response,
        FilterChain filterChain
    ) throws ServletException, IOException {
        long contentLength = request.getContentLengthLong();
        if (contentLength > maxBodyBytes) {
            writePayloadTooLarge(request, response);
            return;
        }

        HttpServletRequest boundedRequest = new BoundedBodyHttpServletRequest(request, maxBodyBytes);
        try {
            filterChain.doFilter(boundedRequest, response);
        } catch (ServletException | IOException | RuntimeException ex) {
            if (hasPayloadTooLargeCause(ex)) {
                if (!response.isCommitted()) {
                    writePayloadTooLarge(request, response);
                }
                return;
            }
            throw ex;
        }
    }

    private void writePayloadTooLarge(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setStatus(HttpStatus.PAYLOAD_TOO_LARGE.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        ApiErrorResponse error = ApiErrorResponse.of(
            HttpStatus.PAYLOAD_TOO_LARGE.value(),
            "PAYLOAD_TOO_LARGE",
            "Request body exceeds maximum allowed size of " + maxBodyBytes + " bytes",
            request.getRequestURI()
        );
        objectMapper.writeValue(response.getWriter(), error);
    }

    private boolean hasPayloadTooLargeCause(Throwable ex) {
        Throwable current = ex;
        while (current != null) {
            if (current instanceof PayloadTooLargeException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    public static class PayloadTooLargeException extends IOException {
        public PayloadTooLargeException(long limit) {
            super("Request body exceeded limit of " + limit + " bytes");
        }
    }

    private static final class BoundedBodyHttpServletRequest extends HttpServletRequestWrapper {

        private final long maxBytes;
        private ServletInputStream wrappedStream;
        private BufferedReader wrappedReader;

        private BoundedBodyHttpServletRequest(HttpServletRequest request, long maxBytes) {
            super(request);
            this.maxBytes = maxBytes;
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            if (wrappedStream == null) {
                wrappedStream = new BoundedServletInputStream(super.getInputStream(), maxBytes);
            }
            return wrappedStream;
        }

        @Override
        public BufferedReader getReader() throws IOException {
            if (wrappedReader == null) {
                String encoding = getCharacterEncoding() != null ? getCharacterEncoding() : StandardCharsets.UTF_8.name();
                wrappedReader = new BufferedReader(new InputStreamReader(getInputStream(), encoding));
            }
            return wrappedReader;
        }
    }

    private static final class BoundedServletInputStream extends ServletInputStream {

        private final ServletInputStream delegate;
        private final long maxBytes;
        private long bytesRead = 0L;

        private BoundedServletInputStream(ServletInputStream delegate, long maxBytes) {
            this.delegate = delegate;
            this.maxBytes = maxBytes;
        }

        @Override
        public int read() throws IOException {
            int data = delegate.read();
            if (data != -1) {
                incrementAndCheck(1);
            }
            return data;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int count = delegate.read(b, off, len);
            if (count > 0) {
                incrementAndCheck(count);
            }
            return count;
        }

        private void incrementAndCheck(int count) throws IOException {
            bytesRead += count;
            if (bytesRead > maxBytes) {
                throw new PayloadTooLargeException(maxBytes);
            }
        }

        @Override
        public boolean isFinished() {
            return delegate.isFinished();
        }

        @Override
        public boolean isReady() {
            return delegate.isReady();
        }

        @Override
        public void setReadListener(ReadListener readListener) {
            delegate.setReadListener(readListener);
        }
    }
}
