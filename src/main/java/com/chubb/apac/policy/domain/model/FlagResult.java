package com.chubb.apac.policy.domain.model;

import java.util.List;
import java.util.UUID;

/**
 * Outcome of a bulk flag request (A2): each requested ID is in exactly one list, in request order.
 * Only {@code flaggedIds} changed anything, so only they produce events.
 */
public record FlagResult(List<UUID> flaggedIds, List<UUID> alreadyFlaggedIds, List<UUID> notFoundIds) {

    public FlagResult {
        flaggedIds = List.copyOf(flaggedIds);
        alreadyFlaggedIds = List.copyOf(alreadyFlaggedIds);
        notFoundIds = List.copyOf(notFoundIds);
    }
}
