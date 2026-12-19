package com.apps.mindlog.before.dto.response;

import com.apps.mindlog.ai.job.JobStatus;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public final class BeforeRebuttalResponse {
    private BeforeRebuttalResponse() {}
    public record Accepted(UUID jobId, JobStatus status, long inputVersion) {}
    public record SimilarRecord(long beforeLogId, LocalDate scheduledAt, String situationTypeName,
                                int expectedScore, int actualScore) {}
    public enum SimilarRecordsStatus { AVAILABLE, EMPTY, FAILED }
    public record Result(String feedbackContent, List<SimilarRecord> similarRecords,
                         String similarRecordsComment, SimilarRecordsStatus similarRecordsStatus) {}
    public record Poll(UUID jobId, JobStatus status, long inputVersion, OffsetDateTime completedAt,
                       Result result, com.apps.mindlog.ai.job.JobResponse.Failure failure) {}
}
