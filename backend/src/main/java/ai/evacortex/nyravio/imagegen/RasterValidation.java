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
package ai.evacortex.nyravio.imagegen;

import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

final class RasterValidation {
    static final int MAX_BYTES = 8 * 1024 * 1024;
    private RasterValidation() {}

    static GeneratedImageData decode(byte[] bytes, String format, String revised) {
        if (bytes.length < 20 || bytes.length > MAX_BYTES) throw invalid();
        switch (format) {
            case "png" -> validatePng(ByteBuffer.wrap(bytes));
            case "jpeg" -> {
                if (bytes[0] != -1 || bytes[1] != -40 || bytes[bytes.length - 2] != -1
                        || bytes[bytes.length - 1] != -39) throw invalid();
            }
            default -> throw invalid();
        }
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReadersByFormatName(format);
            if (!readers.hasNext()) throw invalid();
            var reader = readers.next();
            try {
                reader.setInput(input, true, true);
                reader.addIIOReadWarningListener((ignored, warning) -> { throw invalid(); });
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > 3840 || height > 3840
                        || (long) width * height > 8_294_400) throw invalid();
                reader.read(0).flush();
                return new GeneratedImageData(bytes, "image/" + format, width, height, revised);
            } finally {
                reader.dispose();
            }
        } catch (Exception malformed) {
            throw invalid();
        }
    }

    private static void validatePng(ByteBuffer input) {
        if (input.getLong() != 0x89504E470D0A1A0AL) throw invalid();
        boolean data = false;
        for (int chunk = 0; chunk < 4096 && input.remaining() >= 12; chunk++) {
            int length = input.getInt();
            if (length < 0 || length > input.remaining() - 8) throw invalid();
            var crc = new CRC32();
            crc.update(input.array(), input.position(), length + 4);
            int type = input.getInt();
            input.position(input.position() + length);
            if ((int) crc.getValue() != input.getInt()) throw invalid();
            if (chunk == 0 && (type != 0x49484452 || length != 13)) throw invalid();
            if (type == 0x49444154) data = true;
            if (type == 0x49454E44 && length == 0 && data && !input.hasRemaining()) return;
        }
        throw invalid();
    }

    static ImageGenerationException invalid() {
        return new ImageGenerationException("Invalid or unsupported image response.");
    }
}
