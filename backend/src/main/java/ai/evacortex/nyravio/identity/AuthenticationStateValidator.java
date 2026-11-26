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
package ai.evacortex.nyravio.identity;

/**
 * Authoritative three-tier authentication state check: revocation, session
 * existence, and security epoch.  Each check uses a time-bounded cache for
 * performance but falls back to the database on miss.  Any infrastructure
 * failure results in rejection (fail-closed).
 */
public interface AuthenticationStateValidator {

    AuthenticationResult validate(TokenClaims claims);
}
