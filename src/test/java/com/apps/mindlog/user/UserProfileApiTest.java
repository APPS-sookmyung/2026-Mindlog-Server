package com.apps.mindlog.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.apps.mindlog.global.security.AccessTokenCodec;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest
@AutoConfigureMockMvc
@Import(UserProfileApiTest.Database.class)
@TestPropertySource(properties = "mindlog.security.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
class UserProfileApiTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired AccessTokenCodec tokens;
    private long userId;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM refresh_sessions");
        jdbc.update("DELETE FROM social_accounts");
        jdbc.update("DELETE FROM users");
        jdbc.update("INSERT INTO emotion_characters(id,code,name,display_order,active,created_at,updated_at) VALUES " +
                "(1,'anger','화남',1,true,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)," +
                "(2,'neutral','보통',2,true,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)," +
                "(3,'happiness','행복',3,true,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)," +
                "(4,'sadness','슬픔',4,false,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP) ON CONFLICT(id) DO UPDATE SET active=excluded.active,code=excluded.code,name=excluded.name");
        jdbc.update("""
                INSERT INTO users(email,password_hash,nickname,representative_character_id,current_emotion_code,
                    baseline_discomfort_score,gender,birth_year,onboarding_completed,onboarding_completed_at,
                    data_generation,account_status,after_reminder_enabled,weekly_report_start_day,created_at,updated_at)
                VALUES('profile@example.com','hash','Old Name',1,'sadness',60,'female',2000,true,
                    TIMESTAMPTZ '2026-11-23 10:00:00+00',0,'active',true,'sun',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                """);
        userId = jdbc.queryForObject("SELECT id FROM users WHERE email='profile@example.com'", Long.class);
        jdbc.update("""
                INSERT INTO user_agreements(user_id,agreement_type,agreement_version,agreed,agreed_at)
                VALUES (?, 'terms','1.0',true,CURRENT_TIMESTAMP),
                       (?, 'privacy','1.0',true,CURRENT_TIMESTAMP),
                       (?, 'sensitive','1.0',true,CURRENT_TIMESTAMP)
                """, userId, userId, userId);
    }

    @Test
    void getMeReturnsAuthenticatedUsersStoredProfileAndProvider() throws Exception {
        String access = tokens.issue(userId, Instant.now());
        mvc.perform(get("/api/users/me").header("X-API-Version", "1").header("Authorization", "Bearer " + access))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(userId))
                .andExpect(jsonPath("$.email").value("profile@example.com"))
                .andExpect(jsonPath("$.nickname").value("Old Name"))
                .andExpect(jsonPath("$.representativeCharacterId").value(1))
                .andExpect(jsonPath("$.representativeCharacter.code").value("anger"))
                .andExpect(jsonPath("$.currentEmotionCode").value("sadness"))
                .andExpect(jsonPath("$.gender").value("female"))
                .andExpect(jsonPath("$.loginProvider").value("email"))
                .andExpect(jsonPath("$.onboardingCompleted").value(true))
                .andExpect(jsonPath("$.onboardingCompletedAt").isNotEmpty())
                .andExpect(jsonPath("$.createdAt").isNotEmpty());
    }

    @Test
    void patchUpdatesOnlyProvidedFieldsAndDoesNotTouchSameValues() throws Exception {
        String access = tokens.issue(userId, Instant.now());
        String before = jdbc.queryForObject("SELECT updated_at::text FROM users WHERE id=?", String.class, userId);
        mvc.perform(patch("/api/users/me/profile").header("X-API-Version", "1").header("Authorization", "Bearer " + access)
                        .contentType("application/json").content("{\"nickname\":\"  New Name  \"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.nickname").value("New Name"))
                .andExpect(jsonPath("$.representativeCharacter.id").value(1));
        String afterFirstPatch = jdbc.queryForObject("SELECT updated_at::text FROM users WHERE id=?", String.class, userId);
        assertThat(afterFirstPatch).isNotEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT current_emotion_code FROM users WHERE id=?", String.class, userId)).isEqualTo("sadness");
        assertThat(jdbc.queryForObject("SELECT baseline_discomfort_score FROM users WHERE id=?", Integer.class, userId)).isEqualTo(60);
        mvc.perform(patch("/api/users/me/profile").header("X-API-Version", "1").header("Authorization", "Bearer " + access)
                        .contentType("application/json").content("{\"nickname\":\"New Name\"}"))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT updated_at::text FROM users WHERE id=?", String.class, userId))
                .isEqualTo(afterFirstPatch);
    }

    @Test
    void profileNicknameUsesGraphemeLengthAndDoesNotRevalidateUnsentStoredNickname() throws Exception {
        jdbc.update("UPDATE users SET nickname=? WHERE id=?", "x".repeat(21), userId);
        String access = tokens.issue(userId, Instant.now());
        mvc.perform(patch("/api/users/me/profile").header("X-API-Version", "1").header("Authorization", "Bearer " + access)
                        .contentType("application/json").content("{\"representativeCharacterId\":3}"))
                .andExpect(status().isOk());

        String family = "👨‍👩‍👧‍👦";
        mvc.perform(patch("/api/users/me/profile").header("X-API-Version", "1").header("Authorization", "Bearer " + access)
                        .contentType("application/json").content("{\"nickname\":\"" + family.repeat(20) + "\"}"))
                .andExpect(status().isOk());
        mvc.perform(patch("/api/users/me/profile").header("X-API-Version", "1").header("Authorization", "Bearer " + access)
                        .contentType("application/json").content("{\"nickname\":\"" + family.repeat(21) + "\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void patchRejectsEmptyNullInvalidNicknameAndInactiveCharacter() throws Exception {
        String access = tokens.issue(userId, Instant.now());
        for (String body : new String[]{"{}", "{\"nickname\":null}", "{\"nickname\":\"   \"}",
                "{\"nickname\":\"bad\\nname\"}", "{\"nickname\":\"123456789012345678901\"}",
                "{\"representativeCharacterId\":4}", "{\"gender\":\"female\"}",
                "{\"gender\":\"female\",\"birthYear\":2013}"}) {
            mvc.perform(patch("/api/users/me/profile").header("X-API-Version", "1").header("Authorization", "Bearer " + access)
                            .contentType("application/json").content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.type").value("https://api.mindlog.com/problems/validation-error"));
        }
    }

    @Test
    void patchCanChangeActiveCharacterButDoesNotChangeCurrentEmotion() throws Exception {
        String access = tokens.issue(userId, Instant.now());
        MvcResult result = mvc.perform(patch("/api/users/me/profile").header("X-API-Version", "1").header("Authorization", "Bearer " + access)
                        .contentType("application/json").content("{\"representativeCharacterId\":3}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.representativeCharacter.code").value("happiness")).andReturn();
        assertThat(jdbc.queryForObject("SELECT representative_character_id FROM users WHERE id=?", Long.class, userId)).isEqualTo(3L);
        assertThat(jdbc.queryForObject("SELECT current_emotion_code FROM users WHERE id=?", String.class, userId)).isEqualTo("sadness");
        assertThat(result.getResponse().getContentAsString()).contains("updatedAt");
    }

    @Test
    void patchSavesRequiredGoogleOnboardingProfileFields() throws Exception {
        jdbc.update("UPDATE users SET gender=NULL,birth_year=NULL,account_status='onboarding',onboarding_completed=false WHERE id=?", userId);
        String access = tokens.issue(userId, Instant.now());
        mvc.perform(patch("/api/users/me/profile").header("X-API-Version", "1")
                        .header("Authorization", "Bearer " + access).contentType("application/json")
                        .content("{\"gender\":\"female\",\"birthYear\":2000}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.gender").value("female"))
                .andExpect(jsonPath("$.birthYear").value(2000));
        assertThat(jdbc.queryForObject("SELECT gender FROM users WHERE id=?", String.class, userId)).isEqualTo("female");
        assertThat(jdbc.queryForObject("SELECT birth_year FROM users WHERE id=?", Integer.class, userId)).isEqualTo(2000);
    }

    @Test
    void endpointsRequireAuthentication() throws Exception {
        mvc.perform(get("/api/users/me").header("X-API-Version", "1")).andExpect(status().isUnauthorized());
        mvc.perform(patch("/api/users/me/profile").header("X-API-Version", "1").contentType("application/json")
                        .content("{\"nickname\":\"Name\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void onboardingSavesAllFieldsAndRepeatedRequestPreservesOriginalValues() throws Exception {
        jdbc.update("UPDATE users SET onboarding_completed=false,onboarding_completed_at=NULL,account_status='onboarding',current_emotion_code=NULL,baseline_discomfort_score=NULL WHERE id=?", userId);
        jdbc.update("INSERT INTO situation_types(id,name,display_order,active,onboarding_selectable,before_selectable,created_at,updated_at) VALUES (1,'Work',1,true,true,false,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP) ON CONFLICT(id) DO UPDATE SET active=true,onboarding_selectable=true,name='Work'");
        jdbc.update("INSERT INTO body_symptoms(id,name,description,symptom_type,display_order,active,onboarding_selectable,after_selectable,created_at,updated_at) VALUES (1,'Tension','', 'physical',1,true,true,false,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP) ON CONFLICT(id) DO UPDATE SET active=true,onboarding_selectable=true,name='Tension'");
        String access = tokens.issue(userId, Instant.now());
        String request = "{\"currentEmotionCode\":\"anger\",\"baselineDiscomfortScore\":0,\"situationTypeIds\":[1],\"bodySymptomIds\":[1]}";
        mvc.perform(put("/api/users/me/onboarding").header("X-API-Version", "1").header("Authorization", "Bearer " + access)
                        .contentType("application/json").content(request))
                .andDo(result -> { if (result.getResponse().getStatus() >= 500)
                    System.err.println("Onboarding API error response: " + result.getResponse().getContentAsString()); })
                .andExpect(status().isOk()).andExpect(jsonPath("$.currentEmotionCode").value("anger"))
                .andExpect(jsonPath("$.baselineDiscomfortScore").value(0)).andExpect(jsonPath("$.situationTypes[0].id").value(1))
                .andExpect(jsonPath("$.situationTypes[0].name").value("Work")).andExpect(jsonPath("$.bodySymptoms[0].name").value("Tension"))
                .andExpect(jsonPath("$.onboardingCompleted").value(true)).andExpect(jsonPath("$.onboardingCompletedAt").isNotEmpty());
        mvc.perform(put("/api/users/me/onboarding").header("X-API-Version", "1").header("Authorization", "Bearer " + access)
                        .contentType("application/json").content("{}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.currentEmotionCode").value("anger"))
                .andExpect(jsonPath("$.baselineDiscomfortScore").value(0));
        assertThat(jdbc.queryForObject("SELECT account_status FROM users WHERE id=?", String.class, userId)).isEqualTo("active");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_onboarding_situations WHERE user_id=?", Integer.class, userId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_onboarding_symptoms WHERE user_id=?", Integer.class, userId)).isEqualTo(1);
    }

    @Test
    void onboardingRejectsInvalidValuesWithoutPartialWrites() throws Exception {
        jdbc.update("UPDATE users SET onboarding_completed=false,onboarding_completed_at=NULL,account_status='onboarding',current_emotion_code=NULL,baseline_discomfort_score=NULL WHERE id=?", userId);
        String access = tokens.issue(userId, Instant.now());
        for (String body : new String[]{"{}", "{\"currentEmotionCode\":\"inactive\",\"baselineDiscomfortScore\":4,\"situationTypeIds\":[1],\"bodySymptomIds\":[1]}",
                "{\"currentEmotionCode\":\"anger\",\"baselineDiscomfortScore\":101,\"situationTypeIds\":[1],\"bodySymptomIds\":[1]}",
                "{\"currentEmotionCode\":\"anger\",\"baselineDiscomfortScore\":2147483648,\"situationTypeIds\":[1],\"bodySymptomIds\":[1]}",
                "{\"currentEmotionCode\":\"anger\",\"baselineDiscomfortScore\":-2147483649,\"situationTypeIds\":[1],\"bodySymptomIds\":[1]}",
                "{\"currentEmotionCode\":\"anger\",\"baselineDiscomfortScore\":4,\"situationTypeIds\":[1,1],\"bodySymptomIds\":[1]}",
                "{\"currentEmotionCode\":\"anger\",\"baselineDiscomfortScore\":4,\"situationTypeIds\":[1],\"bodySymptomIds\":[1.5]}"})
            mvc.perform(put("/api/users/me/onboarding").header("X-API-Version", "1").header("Authorization", "Bearer " + access)
                            .contentType("application/json").content(body)).andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT onboarding_completed FROM users WHERE id=?", Boolean.class, userId)).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_onboarding_situations WHERE user_id=?", Integer.class, userId)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_onboarding_symptoms WHERE user_id=?", Integer.class, userId)).isZero();
    }

    @Test
    void onboardingRequiresAuthentication() throws Exception {
        mvc.perform(put("/api/users/me/onboarding").header("X-API-Version", "1").contentType("application/json").content("{}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void patchOnboardingChangesOnlySavedSelectionsAndKeepsPastRecords() throws Exception {
        jdbc.update("INSERT INTO situation_types(id,name,display_order,active,onboarding_selectable,before_selectable,created_at,updated_at) VALUES " +
                "(1,'ReeditSituationOne',1,true,true,true,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP),(2,'ReeditSituationTwo',2,true,true,true,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP) " +
                "ON CONFLICT(id) DO UPDATE SET active=true,onboarding_selectable=true,before_selectable=true,name=excluded.name");
        jdbc.update("INSERT INTO body_symptoms(id,name,description,symptom_type,display_order,active,onboarding_selectable,after_selectable,created_at,updated_at) VALUES " +
                "(1,'ReeditSymptomOne','', 'physical',1,true,true,false,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP),(2,'ReeditSymptomTwo','', 'behavioral',2,true,true,false,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP) " +
                "ON CONFLICT(id) DO UPDATE SET active=true,onboarding_selectable=true,name=excluded.name");
        jdbc.update("INSERT INTO user_onboarding_situations(user_id,situation_type_id,created_at) VALUES (?,1,CURRENT_TIMESTAMP)", userId);
        jdbc.update("INSERT INTO user_onboarding_symptoms(user_id,body_symptom_id,created_at) VALUES (?,1,CURRENT_TIMESTAMP)", userId);
        jdbc.update("INSERT INTO before_logs(user_id,situation_type_id,scheduled_at,expected_score,worst_scenario,created_at,updated_at) " +
                "VALUES (?,1,CURRENT_DATE,50,'original',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", userId);
        String access = tokens.issue(userId, Instant.now());
        String completedAt = jdbc.queryForObject("SELECT onboarding_completed_at::text FROM users WHERE id=?", String.class, userId);

        mvc.perform(patch("/api/users/me/onboarding").header("X-API-Version", "1").header("Authorization", "Bearer " + access)
                        .contentType("application/json").content("{\"situationTypeIds\":[2]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentEmotionCode").value("sadness"))
                .andExpect(jsonPath("$.baselineDiscomfortScore").value(60))
                .andExpect(jsonPath("$.situationTypes[0].id").value(2))
                .andExpect(jsonPath("$.bodySymptoms[0].id").value(1));

        mvc.perform(patch("/api/users/me/onboarding").header("X-API-Version", "1").header("Authorization", "Bearer " + access)
                        .contentType("application/json").content("{\"bodySymptomIds\":[2]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.situationTypes[0].id").value(2))
                .andExpect(jsonPath("$.bodySymptoms[0].id").value(2));

        assertThat(jdbc.queryForObject("SELECT current_emotion_code FROM users WHERE id=?", String.class, userId)).isEqualTo("sadness");
        assertThat(jdbc.queryForObject("SELECT baseline_discomfort_score FROM users WHERE id=?", Integer.class, userId)).isEqualTo(60);
        assertThat(jdbc.queryForObject("SELECT onboarding_completed_at::text FROM users WHERE id=?", String.class, userId)).isEqualTo(completedAt);
        assertThat(jdbc.queryForObject("SELECT situation_type_id FROM user_onboarding_situations WHERE user_id=?", Long.class, userId)).isEqualTo(2L);
        assertThat(jdbc.queryForObject("SELECT body_symptom_id FROM user_onboarding_symptoms WHERE user_id=?", Long.class, userId)).isEqualTo(2L);
        assertThat(jdbc.queryForObject("SELECT situation_type_id FROM before_logs WHERE user_id=?", Long.class, userId)).isEqualTo(1L);

        mvc.perform(patch("/api/users/me/onboarding").header("X-API-Version", "1").header("Authorization", "Bearer " + access)
                        .contentType("application/json").content("{\"situationTypeIds\":[999],\"bodySymptomIds\":[1]}"))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT situation_type_id FROM user_onboarding_situations WHERE user_id=?", Long.class, userId)).isEqualTo(2L);
        assertThat(jdbc.queryForObject("SELECT body_symptom_id FROM user_onboarding_symptoms WHERE user_id=?", Long.class, userId)).isEqualTo(2L);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Database {
        @Bean @ServiceConnection PostgreSQLContainer postgres() { return new PostgreSQLContainer("postgres:16-alpine"); }
    }
}
