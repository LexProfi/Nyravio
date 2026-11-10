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
package ai.evacortex.nyravio.config;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

class FlywayRepairConfigurationTest {

    @Test
    void migratesPendingVersionsBeforeExplicitValidation() {
        Flyway flyway = mock(Flyway.class);

        new FlywayRepairConfiguration().repairThenMigrate().migrate(flyway);

        InOrder order = inOrder(flyway);
        order.verify(flyway).migrate();
        order.verify(flyway).validate();
        order.verifyNoMoreInteractions();
        verify(flyway, never()).repair();
    }

    @Test
    void migrationFailurePropagatesWithoutRepairOrPostValidation() {
        Flyway flyway = mock(Flyway.class);
        doThrow(new IllegalStateException("migration failed"))
                .when(flyway).migrate();

        assertThatThrownBy(
                () -> new FlywayRepairConfiguration().repairThenMigrate().migrate(flyway))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("migration failed");

        verify(flyway).migrate();
        verify(flyway, never()).validate();
        verify(flyway, never()).repair();
    }
}
