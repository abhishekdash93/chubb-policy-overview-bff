package com.chubb.apac.policy.domain.port;

/**
 * Drops cached summaries after policy data changed. Called by every write path (flagging now, the
 * status-change consumer in phase 9). Implementations evict only once the caller's transaction has
 * committed, so a rollback never evicts and a reader never re-caches uncommitted data.
 */
public interface PolicySummaryCacheInvalidator {

    void evictSummaries();
}
