package com.yichen.mall.framework.web;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CSV 附件下载出口（M52）：Content-Type / 附件头 / 长度与字节原样透传。
 */
class CsvDownloadTest {

    private static final byte[] BODY = "a,b\n1,2\n".getBytes(StandardCharsets.UTF_8);

    @Test
    void setsUtf8CsvContentType() {
        ResponseEntity<byte[]> response = CsvDownload.of(BODY, "orders-20261224-1530.csv");

        assertEquals(CsvDownload.CSV, response.getHeaders().getContentType());
        assertEquals(StandardCharsets.UTF_8, response.getHeaders().getContentType().getCharset());
    }

    @Test
    void setsAttachmentDispositionAndLength() {
        ResponseEntity<byte[]> response = CsvDownload.of(BODY, "orders-20261224-1530.csv");

        String disposition = response.getHeaders().getContentDisposition().toString();
        assertTrue(disposition.startsWith("attachment"));
        assertTrue(disposition.contains("orders-20261224-1530.csv"));
        assertEquals(BODY.length, response.getHeaders().getContentLength());
    }

    @Test
    void keepsBodyBytesUntouched() {
        assertArrayEquals(BODY, CsvDownload.of(BODY, "x.csv").getBody());
    }

    @Test
    void stampedNameCarriesPrefixAndTimestamp() {
        assertTrue(CsvDownload.stamped("orders").matches("orders-\\d{8}-\\d{4}\\.csv"));
        assertTrue(CsvDownload.stamped("settlements").matches("settlements-\\d{8}-\\d{4}\\.csv"));
        assertEquals(MediaType.parseMediaType("text/csv;charset=UTF-8"), CsvDownload.CSV);
    }
}
