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

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class ContentTypeDetectorTest {

    @Nested
    class MagicBytes {

        @Test
        void detectsPdf() {
            byte[] data = new byte[]{'%', 'P', 'D', 'F', '-', '1', '.', '4'};
            assertThat(ContentTypeDetector.detectFromMagicBytes(data)).isEqualTo("application/pdf");
        }

        @Test
        void detectsPng() {
            byte[] data = new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
            assertThat(ContentTypeDetector.detectFromMagicBytes(data)).isEqualTo("image/png");
        }

        @Test
        void detectsJpeg() {
            byte[] data = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0};
            assertThat(ContentTypeDetector.detectFromMagicBytes(data)).isEqualTo("image/jpeg");
        }

        @Test
        void detectsGif() {
            byte[] data = new byte[]{'G', 'I', 'F', '8', '9', 'a'};
            assertThat(ContentTypeDetector.detectFromMagicBytes(data)).isEqualTo("image/gif");
        }

        @Test
        void detectsZip() {
            byte[] data = new byte[]{'P', 'K', 0x03, 0x04, 0x00};
            assertThat(ContentTypeDetector.detectFromMagicBytes(data)).isEqualTo("application/zip");
        }

        @Test
        void detectsWebp() {
            byte[] data = new byte[]{
                    0x52, 0x49, 0x46, 0x46,
                    0x00, 0x00, 0x00, 0x00,
                    0x57, 0x45, 0x42, 0x50
            };
            assertThat(ContentTypeDetector.detectFromMagicBytes(data)).isEqualTo("image/webp");
        }

        @Test
        void returnsNullForUnknownMagic() {
            byte[] data = new byte[]{0x00, 0x01, 0x02, 0x03, 0x04};
            assertThat(ContentTypeDetector.detectFromMagicBytes(data)).isNull();
        }

        @Test
        void returnsNullForNullData() {
            assertThat(ContentTypeDetector.detectFromMagicBytes(null)).isNull();
        }

        @Test
        void returnsNullForTooShortData() {
            byte[] data = new byte[]{0x01, 0x02};
            assertThat(ContentTypeDetector.detectFromMagicBytes(data)).isNull();
        }

        @Test
        void returnsNullForEmptyData() {
            assertThat(ContentTypeDetector.detectFromMagicBytes(new byte[0])).isNull();
        }

        @Test
        void webpRequiresTwelveBytes() {
            byte[] data = new byte[]{0x52, 0x49, 0x46, 0x46, 0x00, 0x00, 0x00, 0x00, 0x57, 0x45, 0x42};
            assertThat(ContentTypeDetector.detectFromMagicBytes(data)).isNull();
        }
    }

    @Nested
    class Extension {

        @Test
        void detectsPdfExtension() {
            assertThat(ContentTypeDetector.detectFromExtension("document.pdf")).isEqualTo("application/pdf");
        }

        @Test
        void detectsPngExtension() {
            assertThat(ContentTypeDetector.detectFromExtension("image.png")).isEqualTo("image/png");
        }

        @Test
        void detectsJpgExtension() {
            assertThat(ContentTypeDetector.detectFromExtension("photo.jpg")).isEqualTo("image/jpeg");
        }

        @Test
        void detectsJpegExtension() {
            assertThat(ContentTypeDetector.detectFromExtension("photo.jpeg")).isEqualTo("image/jpeg");
        }

        @Test
        void detectsGifExtension() {
            assertThat(ContentTypeDetector.detectFromExtension("anim.gif")).isEqualTo("image/gif");
        }

        @Test
        void detectsSvgExtension() {
            assertThat(ContentTypeDetector.detectFromExtension("icon.svg")).isEqualTo("image/svg+xml");
        }

        @Test
        void detectsWebpExtension() {
            assertThat(ContentTypeDetector.detectFromExtension("photo.webp")).isEqualTo("image/webp");
        }

        @Test
        void detectsTxtExtension() {
            assertThat(ContentTypeDetector.detectFromExtension("readme.txt")).isEqualTo("text/plain");
        }

        @Test
        void detectsCsvExtension() {
            assertThat(ContentTypeDetector.detectFromExtension("data.csv")).isEqualTo("text/csv");
        }

        @Test
        void detectsJsonExtension() {
            assertThat(ContentTypeDetector.detectFromExtension("config.json")).isEqualTo("application/json");
        }

        @Test
        void detectsXmlExtension() {
            assertThat(ContentTypeDetector.detectFromExtension("feed.xml")).isEqualTo("application/xml");
        }

        @Test
        void detectsHtmlExtension() {
            assertThat(ContentTypeDetector.detectFromExtension("page.html")).isEqualTo("text/html");
        }

        @Test
        void detectsHtmExtension() {
            assertThat(ContentTypeDetector.detectFromExtension("page.htm")).isEqualTo("text/html");
        }

        @Test
        void detectsMdExtension() {
            assertThat(ContentTypeDetector.detectFromExtension("notes.md")).isEqualTo("text/markdown");
        }

        @Test
        void detectsZipExtension() {
            assertThat(ContentTypeDetector.detectFromExtension("archive.zip")).isEqualTo("application/zip");
        }

        @Test
        void detectsDocxExtension() {
            assertThat(ContentTypeDetector.detectFromExtension("doc.docx"))
                    .isEqualTo("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        }

        @Test
        void detectsXlsxExtension() {
            assertThat(ContentTypeDetector.detectFromExtension("sheet.xlsx"))
                    .isEqualTo("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        }

        @Test
        void detectsPptxExtension() {
            assertThat(ContentTypeDetector.detectFromExtension("slides.pptx"))
                    .isEqualTo("application/vnd.openxmlformats-officedocument.presentationml.presentation");
        }

        @Test
        void caseInsensitive() {
            assertThat(ContentTypeDetector.detectFromExtension("IMAGE.PNG")).isEqualTo("image/png");
        }

        @Test
        void returnsNullForUnknownExtension() {
            assertThat(ContentTypeDetector.detectFromExtension("file.xyz")).isNull();
        }

        @Test
        void returnsNullForNullFilename() {
            assertThat(ContentTypeDetector.detectFromExtension(null)).isNull();
        }

        @Test
        void returnsNullForBlankFilename() {
            assertThat(ContentTypeDetector.detectFromExtension("  ")).isNull();
        }

        @Test
        void returnsNullForNoExtension() {
            assertThat(ContentTypeDetector.detectFromExtension("Makefile")).isNull();
        }

        @Test
        void returnsNullForTrailingDot() {
            assertThat(ContentTypeDetector.detectFromExtension("file.")).isNull();
        }

        @Test
        void usesLastDotForMultipleDots() {
            assertThat(ContentTypeDetector.detectFromExtension("archive.tar.gz")).isNull();
        }
    }

    @Nested
    class Detect {

        @Test
        void magicBytesTakePrecedence() {
            byte[] pngData = new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
            assertThat(ContentTypeDetector.detect(pngData, "image.jpg")).isEqualTo("image/png");
        }

        @Test
        void fallsBackToExtension() {
            byte[] unknownData = new byte[]{0x01, 0x02, 0x03, 0x04, 0x05};
            assertThat(ContentTypeDetector.detect(unknownData, "file.json")).isEqualTo("application/json");
        }

        @Test
        void returnsDefaultForUnknown() {
            byte[] unknownData = new byte[]{0x01, 0x02, 0x03, 0x04, 0x05};
            assertThat(ContentTypeDetector.detect(unknownData, "file.xyz"))
                    .isEqualTo(ContentTypeDetector.DEFAULT_CONTENT_TYPE);
        }

        @Test
        void handlesNullDataWithExtension() {
            assertThat(ContentTypeDetector.detect(null, "file.pdf")).isEqualTo("application/pdf");
        }

        @Test
        void handlesNullDataAndNullFilename() {
            assertThat(ContentTypeDetector.detect(null, null))
                    .isEqualTo(ContentTypeDetector.DEFAULT_CONTENT_TYPE);
        }

        @Test
        void handlesEmptyDataWithExtension() {
            assertThat(ContentTypeDetector.detect(new byte[0], "file.png")).isEqualTo("image/png");
        }

        @Test
        void docxDetectedAsDocxNotZip() {
            byte[] zipMagic = new byte[]{'P', 'K', 0x03, 0x04, 0x00, 0x00, 0x00, 0x00};
            assertThat(ContentTypeDetector.detect(zipMagic, "document.docx"))
                    .isEqualTo("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        }

        @Test
        void xlsxDetectedAsXlsxNotZip() {
            byte[] zipMagic = new byte[]{'P', 'K', 0x03, 0x04, 0x00, 0x00, 0x00, 0x00};
            assertThat(ContentTypeDetector.detect(zipMagic, "sheet.xlsx"))
                    .isEqualTo("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        }

        @Test
        void pptxDetectedAsPptxNotZip() {
            byte[] zipMagic = new byte[]{'P', 'K', 0x03, 0x04, 0x00, 0x00, 0x00, 0x00};
            assertThat(ContentTypeDetector.detect(zipMagic, "slides.pptx"))
                    .isEqualTo("application/vnd.openxmlformats-officedocument.presentationml.presentation");
        }

        @Test
        void plainZipStaysAsZip() {
            byte[] zipMagic = new byte[]{'P', 'K', 0x03, 0x04, 0x00, 0x00, 0x00, 0x00};
            assertThat(ContentTypeDetector.detect(zipMagic, "archive.zip")).isEqualTo("application/zip");
        }

        @Test
        void zipMagicWithUnknownExtensionStaysAsZip() {
            byte[] zipMagic = new byte[]{'P', 'K', 0x03, 0x04, 0x00, 0x00, 0x00, 0x00};
            assertThat(ContentTypeDetector.detect(zipMagic, "file.xyz")).isEqualTo("application/zip");
        }
    }

    @Nested
    class SafeDownloadContentType {

        @Test
        void blocksSvg() {
            assertThat(ContentTypeDetector.safeDownloadContentType("image/svg+xml"))
                    .isEqualTo("application/octet-stream");
        }

        @Test
        void blocksHtml() {
            assertThat(ContentTypeDetector.safeDownloadContentType("text/html"))
                    .isEqualTo("application/octet-stream");
        }

        @Test
        void blocksXhtml() {
            assertThat(ContentTypeDetector.safeDownloadContentType("application/xhtml+xml"))
                    .isEqualTo("application/octet-stream");
        }

        @Test
        void blocksXml() {
            assertThat(ContentTypeDetector.safeDownloadContentType("application/xml"))
                    .isEqualTo("application/octet-stream");
        }

        @Test
        void blocksTextXml() {
            assertThat(ContentTypeDetector.safeDownloadContentType("text/xml"))
                    .isEqualTo("application/octet-stream");
        }

        @Test
        void blocksSvgWithCharset() {
            assertThat(ContentTypeDetector.safeDownloadContentType("image/svg+xml; charset=utf-8"))
                    .isEqualTo("application/octet-stream");
        }

        @Test
        void allowsPdf() {
            assertThat(ContentTypeDetector.safeDownloadContentType("application/pdf"))
                    .isEqualTo("application/pdf");
        }

        @Test
        void allowsPng() {
            assertThat(ContentTypeDetector.safeDownloadContentType("image/png"))
                    .isEqualTo("image/png");
        }

        @Test
        void allowsPlainText() {
            assertThat(ContentTypeDetector.safeDownloadContentType("text/plain"))
                    .isEqualTo("text/plain");
        }

        @Test
        void handlesNull() {
            assertThat(ContentTypeDetector.safeDownloadContentType(null))
                    .isEqualTo("application/octet-stream");
        }
    }
}
