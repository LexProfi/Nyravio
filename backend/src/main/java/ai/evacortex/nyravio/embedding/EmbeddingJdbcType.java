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
package ai.evacortex.nyravio.embedding;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.type.descriptor.ValueBinder;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.jdbc.BasicBinder;
import org.hibernate.type.descriptor.jdbc.VarcharJdbcType;

public class EmbeddingJdbcType extends VarcharJdbcType {
    @Override
    public <T> ValueBinder<T> getBinder(JavaType<T> javaType) {
        return new BasicBinder<>(javaType, this) {
            @Override
            protected void doBind(PreparedStatement statement, T value, int index,
                                  WrapperOptions options) throws SQLException {
                statement.setObject(index, javaType.unwrap(value, String.class, options),
                        bindingType(options));
            }

            @Override
            protected void doBind(CallableStatement statement, T value, String name,
                                  WrapperOptions options) throws SQLException {
                statement.setObject(name, javaType.unwrap(value, String.class, options),
                        bindingType(options));
            }

            @Override
            protected void doBindNull(PreparedStatement statement, int index,
                                      WrapperOptions options) throws SQLException {
                statement.setNull(index, bindingType(options));
            }

            @Override
            protected void doBindNull(CallableStatement statement, String name,
                                      WrapperOptions options) throws SQLException {
                statement.setNull(name, bindingType(options));
            }
        };
    }

    // PostgreSQL infers either vector or text from the column when the parameter is untyped.
    private static int bindingType(WrapperOptions options) {
        return options.getDialect() instanceof PostgreSQLDialect ? Types.OTHER : Types.VARCHAR;
    }
}
