package com.ssrtvb.tiktoklivetranslate;

import org.junit.Test;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.util.concurrent.CancellationException;
import java.util.concurrent.RejectedExecutionException;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class RetryPolicyTest {
    @Test public void transientServiceStatusesMayRetry() {
        for (int status : new int[]{408, 429, 500, 503, 599}) {
            assertTrue("HTTP " + status, RetryPolicy.retryable(service(status)));
        }
    }

    @Test public void authenticationAndOtherPermanentStatusesNeverRetry() {
        for (int status : new int[]{200, 301, 400, 401, 403, 404, 409, 422, 499, 600}) {
            assertFalse("HTTP " + status, RetryPolicy.retryable(service(status)));
            assertFalse("Explicit flag cannot retry HTTP " + status,
                    RetryPolicy.retryable(flagged(status, true)));
        }
    }

    @Test public void localResponseAndConfigurationFailuresDoNotRetry() {
        for (String message : new String[]{"Invalid API key", "Invalid translation API address",
                "The translation service returned an invalid response",
                "The translation service returned an incomplete or blocked response",
                "Protected text could not be restored"}) {
            assertFalse(message, RetryPolicy.retryable(
                    new AiTranslationClient.TranslationException(0, message, 0)));
        }
        assertFalse(RetryPolicy.retryable(flagged(0, false)));
    }

    @Test public void explicitSanitizedNetworkFailureMayRetry() {
        assertTrue(RetryPolicy.retryable(flagged(0, true)));
        assertTrue(RetryPolicy.retryable(new IOException("Network unavailable")));
        assertTrue(RetryPolicy.retryable(new SocketTimeoutException("Translation timed out")));
    }

    @Test public void clientMayVetoRetryOfOtherwiseTransientStatus() {
        for (int status : new int[]{408, 429, 500, 503, 599}) {
            assertFalse("HTTP " + status, RetryPolicy.retryable(flagged(status, false)));
        }
    }

    @Test public void cancellationInterruptionAndQueueRejectionNeverRetry() {
        assertFalse(RetryPolicy.retryable(new InterruptedIOException("Request interrupted")));
        assertFalse(RetryPolicy.retryable(new InterruptedException("Request interrupted")));
        assertFalse(RetryPolicy.retryable(new CancellationException("Request cancelled")));
        assertFalse(RetryPolicy.retryable(new RejectedExecutionException("Queue full")));
        assertFalse(RetryPolicy.retryable(new IllegalArgumentException("Invalid settings")));
        assertFalse(RetryPolicy.retryable(null));
    }

    private static AiTranslationClient.TranslationException service(int status) {
        return new AiTranslationClient.TranslationException(status, "Service failure", 0);
    }

    private static AiTranslationClient.TranslationException flagged(int status, boolean retryable) {
        return new AiTranslationClient.TranslationException(status, "Sanitized failure", 0,
                AiTranslationClient.ServiceHint.NONE, retryable);
    }
}
