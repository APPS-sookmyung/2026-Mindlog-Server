package com.apps.mindlog.global.monitoring;

import io.sentry.SentryClient;
import io.sentry.SentryEvent;
import io.sentry.SentryLevel;
import io.sentry.SentryOptions;
import io.sentry.protocol.Message;

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/**
 * Isolated Sentry client: only explicit safe metadata, never exceptions, SQL, request bodies or
 * user profiles.
 */
@Component
public class OperationsReporter implements AutoCloseable {
    private final SentryClient client;

    public OperationsReporter(@Value("${mindlog.operations.sentry-dsn:}") String dsn) {
        var options = new SentryOptions();
        options.setDsn(dsn);
        options.setSendDefaultPii(false);
        options.setAttachStacktrace(false);
        client = dsn.isBlank() ? null : new SentryClient(options);
    }

    public void failure(long userId, String job, LocalDate date, String reason) {
        LoggerFactory.getLogger(getClass())
                .warn(
                        "Background operation failed: userId={}, job={}, date={}, reason={}",
                        userId,
                        job,
                        date,
                        reason);
        if (client == null) return;
        try {
            var event = new SentryEvent();
            event.setLevel(SentryLevel.ERROR);
            var message = new Message();
            message.setMessage("Mindlog background operation failed");
            event.setMessage(message);
            event.setTag("job", job);
            event.setTag("date", date.toString());
            event.setTag("reason", reason);
            event.setExtra("userId", userId);
            client.captureEvent(event);
        } catch (RuntimeException ignored) {
            /* Monitoring must not stop the next user's job. */
        }
    }

    @jakarta.annotation.PreDestroy
    @Override
    public void close() {
        if (client != null) client.close();
    }
}
