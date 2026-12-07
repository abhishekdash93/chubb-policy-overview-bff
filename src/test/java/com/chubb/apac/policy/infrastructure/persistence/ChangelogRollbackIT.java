package com.chubb.apac.policy.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.chubb.apac.policy.AbstractIntegrationTest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import liquibase.Scope;
import liquibase.command.CommandScope;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Test;

/**
 * Every changeset can be applied, rolled back and applied again, including the `perf` data (D25),
 * which never runs by default. Uses a scratch database in the shared container so the app's
 * database is untouched.
 */
class ChangelogRollbackIT extends AbstractIntegrationTest {

    private static final String SCRATCH_DB = "rollback_check";

    @Test
    void should_applyRollbackAndReapply_when_allContextsActive() throws Exception {
        try (Connection admin = connect(POSTGRES.getDatabaseName());
             Statement statement = admin.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS " + SCRATCH_DB);
            statement.execute("CREATE DATABASE " + SCRATCH_DB);
        }

        try (Connection connection = connect(SCRATCH_DB)) {
            Database database = DatabaseFactory.getInstance()
                    .findCorrectDatabaseImplementation(new JdbcConnection(connection));
            Scope.child(Scope.Attr.resourceAccessor.name(), new ClassLoaderResourceAccessor(), () ->
                    new CommandScope("updateTestingRollback")
                            .addArgumentValue("database", database)
                            .addArgumentValue("changelogFile", "db/changelog/db.changelog-master.yaml")
                            .addArgumentValue("contexts", "seed,perf")
                            .execute());

            assertThat(count(connection, "SELECT COUNT(*) FROM databasechangelog")).isEqualTo(4);
            assertThat(count(connection, "SELECT COUNT(*) FROM processed_event")).isZero();
            assertThat(count(connection, "SELECT COUNT(*) FROM policy WHERE policy_number < 'POL-100000'"))
                    .isEqualTo(240);
            assertThat(count(connection, "SELECT COUNT(*) FROM policy WHERE policy_number >= 'POL-100000'"))
                    .isEqualTo(100_000);
            assertThat(count(connection, """
                    SELECT COUNT(*) FROM policy WHERE
                         (status = 'ACTIVE' AND (effective_date > CURRENT_DATE OR expiry_date <= CURRENT_DATE))
                      OR (status = 'EXPIRED' AND expiry_date >= CURRENT_DATE)
                      OR (status = 'PENDING' AND effective_date <= CURRENT_DATE)""")).isZero();
        }
    }

    private static Connection connect(String databaseName) throws Exception {
        String url = POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName() + "?", "/" + databaseName + "?");
        return DriverManager.getConnection(url, POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static long count(Connection connection, String sql) throws Exception {
        try (Statement statement = connection.createStatement(); ResultSet rs = statement.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }
}
