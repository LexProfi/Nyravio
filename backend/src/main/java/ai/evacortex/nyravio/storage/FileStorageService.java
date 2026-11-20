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
package ai.evacortex.nyravio.storage;

import java.io.InputStream;
import java.util.Optional;

public interface FileStorageService {

    WriteResult write(String logicalPath, byte[] data);

    Optional<byte[]> read(String logicalPath);

    /**
     * Opens a streaming read handle for the given file.
     * The caller is responsible for closing the returned stream.
     */
    Optional<InputStream> readStream(String logicalPath);

    boolean delete(String logicalPath);

    boolean exists(String logicalPath);
}
