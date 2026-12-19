package com.apps.mindlog.notification.push;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.MessagingErrorCode;
import com.google.firebase.messaging.Notification;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "mindlog.push.enabled", havingValue = "true")
public class FirebasePushConfiguration {
    @Bean(destroyMethod = "delete")
    FirebaseApp mindlogFirebase(@Value("${mindlog.push.project-id:}") String project)
            throws IOException {
        if (project.isBlank()) throw new IllegalArgumentException("FCM_PROJECT_ID is required");
        var options =
                FirebaseOptions.builder()
                        .setCredentials(GoogleCredentials.getApplicationDefault())
                        .setProjectId(project)
                        .setConnectTimeout(5000)
                        .setReadTimeout(10000)
                        .setWriteTimeout(10000)
                        .build();
        return FirebaseApp.initializeApp(options, "mindlog-" + java.util.UUID.randomUUID());
    }

    @Bean
    @ConditionalOnMissingBean(PushSender.class)
    PushSender firebaseSender(FirebaseApp app) {
        var messaging = FirebaseMessaging.getInstance(app);
        return (token, notificationId, beforeId) -> {
            var message =
                    Message.builder()
                            .setToken(token)
                            .setNotification(
                                    Notification.builder()
                                            .setTitle("저번 불안은 어땠나요?")
                                            .setBody("After를 기록해 볼까요?")
                                            .build())
                            .putData("notificationId", Long.toString(notificationId))
                            .putData("beforeLogId", Long.toString(beforeId))
                            .putData("targetScreen", "4-3-1")
                            .build();
            var call = messaging.sendAsync(message);
            try {
                call.get(20, TimeUnit.SECONDS);
                return PushSender.Outcome.SENT;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return PushSender.Outcome.UNAVAILABLE;
            } catch (Exception failure) {
                if (failure.getCause() instanceof FirebaseMessagingException firebase
                        && firebase.getMessagingErrorCode() == MessagingErrorCode.UNREGISTERED)
                    return PushSender.Outcome.INVALID_TOKEN;
                return PushSender.Outcome.UNAVAILABLE;
            } finally {
                if (!call.isDone()) call.cancel(true);
            }
        };
    }
}
