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
package ai.evacortex.nyravio.common;

import javax.sql.DataSource;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;

/**
 * Provides a DataSource suitable for startup-time metadata probes (database
 * product detection, extension checks) that must not go through the routing
 * DataSource which requires {@code TenantContext}.
 *
 * <p>In multi-tenant mode: returns the {@code controlPlaneDataSource} bean.
 * <br>In single-tenant mode: returns the primary (auto-configured) DataSource.
 */
@Component
public class MetadataDataSourceProvider {

    private final DataSource metadataDataSource;

    public MetadataDataSourceProvider(DataSource dataSource,
                                      ApplicationContext applicationContext) {
        if (applicationContext.containsBean("controlPlaneDataSource")) {
            this.metadataDataSource = applicationContext.getBean(
                    "controlPlaneDataSource", DataSource.class);
        } else {
            this.metadataDataSource = dataSource;
        }
    }

    /** DataSource for metadata queries (database type, extensions, schema info). */
    public DataSource get() {
        return metadataDataSource;
    }
}
