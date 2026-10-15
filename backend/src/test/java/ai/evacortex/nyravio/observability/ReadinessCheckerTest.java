/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

class ReadinessCheckerTest {

    private final DataSource dataSource = mock(DataSource.class);
    private final StartupStatusHolder startupStatus = new StartupStatusHolder();

    @Test
    void checkReturnsFalseWhenStartupIncomplete() {
        ReadinessChecker checker = new ReadinessChecker(dataSource, startupStatus, List.of());

        ReadinessChecker.ReadinessResult result = checker.check();

        assertThat(result.ready()).isFalse();
        assertThat(result.reason()).isEqualTo("startup-incomplete");
    }

    @Test
    void checkReturnsTrueWhenStartupCompleteAndDbReachable() throws Exception {
        startupStatus.onApplicationReady();
        Connection connection = mock(Connection.class);
        Statement statement = mock(Statement.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.createStatement()).thenReturn(statement);

        ReadinessChecker checker = new ReadinessChecker(dataSource, startupStatus, List.of());
        ReadinessChecker.ReadinessResult result = checker.check();

        assertThat(result.ready()).isTrue();
        assertThat(result.reason()).isNull();
    }

    @Test
    void checkReturnsFalseWhenDbUnreachable() throws Exception {
        startupStatus.onApplicationReady();
        when(dataSource.getConnection()).thenThrow(new SQLException("Connection refused"));

        ReadinessChecker checker = new ReadinessChecker(dataSource, startupStatus, List.of());
        ReadinessChecker.ReadinessResult result = checker.check();

        assertThat(result.ready()).isFalse();
        assertThat(result.reason()).isEqualTo("database-unreachable");
    }

    @Test
    void checkReturnsFalseWhenContributorNotReady() throws Exception {
        startupStatus.onApplicationReady();
        Connection connection = mock(Connection.class);
        Statement statement = mock(Statement.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.createStatement()).thenReturn(statement);

        ReadinessContributor failingContributor = new ReadinessContributor() {
            @Override
            public boolean isReady() {
                return false;
            }

            @Override
            public String name() {
                return "llm-provider";
            }
        };

        ReadinessChecker checker = new ReadinessChecker(dataSource, startupStatus, List.of(failingContributor));
        ReadinessChecker.ReadinessResult result = checker.check();

        assertThat(result.ready()).isFalse();
        assertThat(result.reason()).isEqualTo("llm-provider-unavailable");
    }

    @Test
    void checkPassesWhenAllContributorsReady() throws Exception {
        startupStatus.onApplicationReady();
        Connection connection = mock(Connection.class);
        Statement statement = mock(Statement.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.createStatement()).thenReturn(statement);

        ReadinessContributor healthy = new ReadinessContributor() {
            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public String name() {
                return "llm-provider";
            }
        };

        ReadinessChecker checker = new ReadinessChecker(dataSource, startupStatus, List.of(healthy));
        ReadinessChecker.ReadinessResult result = checker.check();

        assertThat(result.ready()).isTrue();
    }
}
