package com.chubb.apac.policy.infrastructure.persistence;

import com.chubb.apac.policy.domain.exception.DuplicateEventException;
import com.chubb.apac.policy.domain.port.ProcessedEventRepository;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * {@code processed_event} through plain JDBC, so the INSERT runs at once rather than at flush time:
 * a racing consumer's primary-key clash surfaces before any status update (A9). Portable SQL, no
 * {@code ON CONFLICT}.
 */
@Component
class ProcessedEventAdapter implements ProcessedEventRepository {

    static final String EXISTS_SQL = "SELECT COUNT(*) FROM processed_event WHERE event_id = ?";
    static final String INSERT_SQL = "INSERT INTO processed_event (event_id, processed_at) VALUES (?, ?)";

    private final JdbcTemplate jdbc;

    ProcessedEventAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean exists(UUID eventId) {
        Integer count = jdbc.queryForObject(EXISTS_SQL, Integer.class, eventId);
        return count != null && count > 0;
    }

    /**
     * Only a duplicate key on this INSERT becomes {@link DuplicateEventException}. The table has no
     * other unique constraint, so it can only mean the event ID; any other failure propagates as is.
     */
    @Override
    public void record(UUID eventId, Instant processedAt) {
        try {
            jdbc.update(INSERT_SQL, eventId, OffsetDateTime.ofInstant(processedAt, ZoneOffset.UTC));
        } catch (DuplicateKeyException e) {
            throw new DuplicateEventException(eventId, e);
        }
    }
}
