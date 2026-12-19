package com.apps.mindlog.user.dto;

import java.time.OffsetDateTime;

public record AgreementResponse(long id, String agreementType, String agreementVersion,
        boolean agreed, OffsetDateTime agreedAt) { }
