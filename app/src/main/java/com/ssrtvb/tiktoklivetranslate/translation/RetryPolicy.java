package com.ssrtvb.tiktoklivetranslate.translation;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;

/** Retry service failures without resubmitting invalid configuration or cancelled work. */
public final class RetryPolicy {
    private RetryPolicy() { }

    public static boolean retryable(Throwable error) {
        if (error instanceof AiTranslationClient.TranslationException) {
            AiTranslationClient.TranslationException failure = (AiTranslationClient.TranslationException) error;
            // The client marks a sanitized transport failure explicitly. Local status-0
            // validation and provider response errors leave this flag false.
            return failure.retryable && (failure.status == 0 || failure.status == 408 || failure.status == 429
                    || failure.status >= 500 && failure.status < 600);
        }
        if (error instanceof SocketTimeoutException) return true;
        return error instanceof IOException && !(error instanceof InterruptedIOException);
    }
}
