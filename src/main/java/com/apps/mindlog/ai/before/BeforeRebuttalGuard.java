package com.apps.mindlog.ai.before;

import com.apps.mindlog.ai.job.AsyncJob;
import com.apps.mindlog.ai.job.JobResultGuard;
import com.apps.mindlog.before.service.BeforeLogAccess;
import org.springframework.stereotype.Component;

@Component
public class BeforeRebuttalGuard implements JobResultGuard {
    private final BeforeLogAccess access;
    public BeforeRebuttalGuard(BeforeLogAccess access) { this.access = access; }
    public boolean available() { return access.available(); }
    @Override public boolean lockAndIsCurrent(AsyncJob job) {
        return access.lock(job.userId()).filter(account -> account.dataGeneration() == job.dataGeneration()
                && account.onboardingCompleted()).isPresent();
    }
}
