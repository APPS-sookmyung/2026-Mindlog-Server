package com.apps.mindlog.auth.service;

import com.apps.mindlog.global.error.ErrorType;
import com.apps.mindlog.global.error.exception.ApiException;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdToken;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.util.Collections;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class GoogleIdTokenVerifier {
    private final String clientId;
    private final Clock clock;
    public GoogleIdTokenVerifier(@Value("${mindlog.security.google-client-id:}") String clientId, Clock clock) {
        this.clientId = clientId; this.clock = clock;
    }

    public Identity verify(String token) {
        try {
            if (clientId == null || clientId.isBlank()) throw new ApiException(ErrorType.INTERNAL_ERROR);
            var verifier = new com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier.Builder(
                    new com.google.api.client.http.javanet.NetHttpTransport(),
                    com.google.api.client.json.gson.GsonFactory.getDefaultInstance())
                    .setAudience(Collections.singletonList(clientId)).build();
            GoogleIdToken parsed = GoogleIdToken.parse(
                    com.google.api.client.json.gson.GsonFactory.getDefaultInstance(), token);
            if (parsed.getPayload().getExpirationTimeSeconds() != null
                    && parsed.getPayload().getExpirationTimeSeconds() <= clock.instant().getEpochSecond())
                throw new ApiException(ErrorType.EXPIRED_ID_TOKEN);
            GoogleIdToken idToken = verifier.verify(token);
            if (idToken == null) throw new ApiException(ErrorType.INVALID_ID_TOKEN);
            var payload = idToken.getPayload();
            if (payload.getExpirationTimeSeconds() == null
                    || payload.getExpirationTimeSeconds() <= clock.instant().getEpochSecond())
                throw new ApiException(ErrorType.EXPIRED_ID_TOKEN);
            String subject = payload.getSubject();
            String email = payload.getEmail();
            if (subject == null || subject.isBlank() || email == null || email.isBlank()
                    || !Boolean.TRUE.equals(payload.getEmailVerified()))
                throw new ApiException(ErrorType.INVALID_ID_TOKEN);
            return new Identity(subject, email, (String) payload.get("name"));
        } catch (ApiException ex) { throw ex; }
        catch (GeneralSecurityException | IOException ex) { throw new ApiException(ErrorType.INTERNAL_ERROR); }
    }
    public record Identity(String subject, String email, String name) { }
}
