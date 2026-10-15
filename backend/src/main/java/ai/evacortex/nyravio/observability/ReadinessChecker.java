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

import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class ReadinessChecker {

    private static final Logger log = LoggerFactory.getLogger(ReadinessChecker.class);
    static final int DB_TIMEOUT_SECONDS = 2;

    private final DataSource dataSource;
    private final StartupStatusHolder startupStatus;
    private final List<ReadinessContributor> contributors;

    public ReadinessChecker(DataSource dataSource,
                            StartupStatusHolder startupStatus,
                            List<ReadinessContributor> contributors) {
        this.dataSource = dataSource;
        this.startupStatus = startupStatus;
        this.contributors = contributors;
    }

    public ReadinessResult check() {
        if (!startupStatus.isReady()) {
            return new ReadinessResult(false, "startup-incomplete");
        }

        try (Connection connection = dataSource.getConnection()) {
            int timeoutMillis = (int) TimeUnit.SECONDS.toMillis(DB_TIMEOUT_SECONDS);
            connection.setNetworkTimeout(Runnable::run, timeoutMillis);
            try (Statement stmt = connection.createStatement()) {
                stmt.setQueryTimeout(DB_TIMEOUT_SECONDS);
                stmt.execute("SELECT 1");
            }
        } catch (Exception e) {
            log.warn("Readiness check failed: database unreachable", e);
            return new ReadinessResult(false, "database-unreachable");
        }

        for (ReadinessContributor contributor : contributors) {
            if (!contributor.isReady()) {
                return new ReadinessResult(false, contributor.name() + "-unavailable");
            }
        }

        return new ReadinessResult(true, null);
    }

    public record ReadinessResult(boolean ready, String reason) {}
}
