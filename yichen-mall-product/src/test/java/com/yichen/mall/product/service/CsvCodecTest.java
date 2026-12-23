package com.yichen.mall.product.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CSV 编解码单测（M44）：运营用 Excel 另存的几种常见形态都要能吃。
 */
class CsvCodecTest {

    private final CsvCodec codec = new CsvCodec();

    @Test
    void parsesSimpleRows() {
        List<List<String>> rows = codec.parse("a,b,c\n1,2,3\n");
        assertEquals(2, rows.size());
        assertEquals(List.of("a", "b", "c"), rows.get(0));
        assertEquals(List.of("1", "2", "3"), rows.get(1));
    }

    @Test
    void stripsUtf8Bom() {
        List<List<String>> rows = codec.parse(CsvCodec.BOM + "spuNo,name\nSP1,a\n");
        assertEquals("spuNo", rows.get(0).get(0));
    }

    @Test
    void handlesCrlf() {
        List<List<String>> rows = codec.parse("a,b\r\n1,2\r\n");
        assertEquals(2, rows.size());
        assertEquals(List.of("1", "2"), rows.get(1));
    }

    @Test
    void keepsQuotedComma() {
        List<List<String>> rows = codec.parse("a,\"x,y\",c\n");
        assertEquals(List.of("a", "x,y", "c"), rows.get(0));
    }

    @Test
    void unescapesDoubledQuotes() {
        List<List<String>> rows = codec.parse("\"say \"\"hi\"\"\",b\n");
        assertEquals("say \"hi\"", rows.get(0).get(0));
    }

    @Test
    void keepsNewlineInsideQuotes() {
        List<List<String>> rows = codec.parse("a,\"line1\nline2\",c\n1,2,3\n");
        assertEquals(2, rows.size());
        assertEquals("line1\nline2", rows.get(0).get(1));
        assertEquals(List.of("1", "2", "3"), rows.get(1));
    }

    @Test
    void skipsBlankLines() {
        List<List<String>> rows = codec.parse("a,b\n\n\n1,2\n   ,  \n");
        assertEquals(2, rows.size());
    }

    @Test
    void parsesLastLineWithoutTrailingNewline() {
        List<List<String>> rows = codec.parse("a,b\n1,2");
        assertEquals(2, rows.size());
        assertEquals(List.of("1", "2"), rows.get(1));
    }

    @Test
    void keepsEmptyCells() {
        List<List<String>> rows = codec.parse("a,,c\n");
        assertEquals(List.of("a", "", "c"), rows.get(0));
    }

    @Test
    void returnsEmptyForBlankInput() {
        assertTrue(codec.parse(null).isEmpty());
        assertTrue(codec.parse("").isEmpty());
    }

    @Test
    void buildQuotesWhenNeeded() {
        String csv = codec.build(List.of(List.of("a", "x,y", "say \"hi\"", "line1\nline2")));
        assertEquals("a,\"x,y\",\"say \"\"hi\"\"\",\"line1\nline2\"\n", csv);
    }

    @Test
    void roundTripsThroughBuildAndParse() {
        List<List<String>> origin = List.of(List.of("spuNo", "name", "sub"), List.of("SP000100", "带,逗号", "含\"引号"));
        List<List<String>> parsed = codec.parse(codec.build(origin));
        assertEquals(origin, parsed);
    }
}
