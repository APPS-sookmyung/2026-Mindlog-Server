package com.apps.mindlog.before.service;

import com.apps.mindlog.ai.common.LlmQuotaGuard;
import com.apps.mindlog.ai.before.BeforeRebuttalWorker;
import com.apps.mindlog.ai.job.*;
import com.apps.mindlog.before.dto.request.BeforeRebuttalRequest;
import com.apps.mindlog.before.dto.response.BeforeRebuttalResponse;
import com.apps.mindlog.global.config.TimeConfig;
import com.apps.mindlog.global.error.ErrorType;
import com.apps.mindlog.global.error.exception.ApiException;
import com.apps.mindlog.global.idempotency.*;
import com.apps.mindlog.reference.service.ReferenceValidator;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
public class BeforeRebuttalService {
    private final BeforeLogAccess access;
    private final ReferenceValidator references;
    private final LlmQuotaGuard quota;
    private final JobStore jobs;
    private final JobQueryService query;
    private final IdempotencyService idempotency;
    private final JsonMapper json;
    private final Clock clock;

    public BeforeRebuttalService(BeforeLogAccess access, ReferenceValidator references, LlmQuotaGuard quota,
            JobStore jobs, JobQueryService query, IdempotencyService idempotency, JsonMapper json, Clock clock) {
        this.access = access; this.references = references; this.quota = quota; this.jobs = jobs;
        this.query = query; this.idempotency = idempotency; this.json = json; this.clock = clock;
    }

    @Transactional
    public IdempotencyRecord request(String key, BeforeRebuttalRequest request) {
        var account = access.current();
        var locked = access.lock(account.id()).orElseThrow(() -> new ApiException(ErrorType.INVALID_TOKEN));
        if (locked.dataGeneration() != account.dataGeneration()) throw new ApiException(ErrorType.INVALID_TOKEN);
        requireOnboarded(locked);
        var scope = new IdempotencyService.Scope(locked.id(), locked.dataGeneration(), "before-rebuttal");
        String requestJson = json.writeValueAsString(request);
        return idempotency.execute(scope, key, requestJson, () -> {
            var nowLocked = access.lock(locked.id()).orElseThrow(() -> new ApiException(ErrorType.INVALID_TOKEN));
            if (nowLocked.dataGeneration() != locked.dataGeneration()) throw new ApiException(ErrorType.INVALID_TOKEN);
            requireOnboarded(nowLocked);
        }, () -> {
            if (jobs.hasActiveBefore(locked.id(), locked.dataGeneration(), JobKind.BEFORE_REBUTTAL))
                throw new ApiException(ErrorType.ANALYSIS_IN_PROGRESS);
            if (request.inputVersion() <= jobs.latestBeforeInputVersion(locked.id(), locked.dataGeneration()))
                throw new ApiException(ErrorType.STALE_INPUT_VERSION);
            var situation = references.requireSituation(request.situationTypeId(), ReferenceValidator.SituationContext.BEFORE);
            LocalDate scheduledAt = request.scheduledAt() == null
                    ? LocalDate.now(clock.withZone(TimeConfig.SEOUL)) : request.scheduledAt();
            if (scheduledAt.isBefore(LocalDate.now(clock.withZone(TimeConfig.SEOUL))))
                throw new ApiException(ErrorType.VALIDATION_ERROR);
            quota.consume(locked.id());
            var snapshot = new InputSnapshot(situation.getId(), situation.getName(), scheduledAt,
                    request.expectedScore(), request.worstScenario().strip());
            UUID jobId = jobs.submit(locked.id(), locked.dataGeneration(), null, null, JobKind.BEFORE_REBUTTAL,
                    request.inputVersion(), UUID.randomUUID(), json.writeValueAsString(snapshot));
            var body = new BeforeRebuttalResponse.Accepted(jobId, JobStatus.PENDING, request.inputVersion());
            return new IdempotencyRecord(202, json.writeValueAsString(body),
                    Map.of("Content-Type", "application/json", "Retry-After", "2"));
        });
    }

    @Transactional(readOnly = true)
    public BeforeRebuttalResponse.Poll poll(UUID jobId, long inputVersion) {
        var account = access.current();
        var base = query.poll(new JobQueryService.Scope(account.id(), account.dataGeneration(),
                JobKind.BEFORE_REBUTTAL, null), jobId);
        if (inputVersion != base.inputVersion()) throw new ApiException(ErrorType.STALE_INPUT_VERSION);
        BeforeRebuttalResponse.Result result = null;
        if (base.status() == JobStatus.COMPLETED && base.result() != null) {
            var stored = json.treeToValue(base.result(), BeforeRebuttalWorker.StoredResult.class);
            result = new BeforeRebuttalResponse.Result(stored.feedbackContent(), stored.similarRecords(),
                    stored.similarRecordsComment(), stored.similarRecordsStatus());
        }
        return new BeforeRebuttalResponse.Poll(base.jobId(), base.status(), base.inputVersion(),
                base.completedAt(), result, base.failure());
    }

    private static void requireOnboarded(com.apps.mindlog.global.security.AccountAccess.Account account) {
        if (!account.onboardingCompleted()) throw new ApiException(ErrorType.ONBOARDING_REQUIRED);
    }
    private record InputSnapshot(long situationTypeId, String situationTypeName, LocalDate scheduledAt,
                                 int expectedScore, String worstScenario) {}
}
