package com.apps.mindlog.notification.push;

/** Provider exceptions and tokens never cross this boundary. */
public interface PushSender {
    enum Outcome {
        SENT,
        INVALID_TOKEN,
        UNAVAILABLE
    }

    Outcome send(String token, long notificationId, long beforeId);
}
