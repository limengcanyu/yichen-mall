package com.yichen.mall.product.service;

import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 极简 CSV 编解码（M44）：只覆盖「运营用 Excel/WPS 编好、程序读写」这一种用法。
 *
 * <p>为什么自己写而不是引 commons-csv：格式只用到 RFC 4180 的最小子集（引号包裹、{@code ""} 转义、
 * 单元格内换行、CRLF/LF），几十行代码即可覆盖，且能直接单测；引依赖反而多一个升级面。
 *
 * <p>两条与中文运营场景相关的处理：<b>去掉 UTF-8 BOM</b>（Excel 另存为 CSV 一定带 BOM，
 * 不去掉第一列表头会变成 {@code \uFEFFspuNo} 匹配不上）、<b>全空行跳过</b>（表格末尾常有空行）。
 */
@Service
public class CsvCodec {

    /** UTF-8 BOM：Excel 另存 CSV 会写，导出时为了双击不乱码也要写。 */
    public static final String BOM = "\uFEFF";

    private static final char QUOTE = '"';
    private static final char COMMA = ',';
    private static final char CR = '\r';
    private static final char LF = '\n';

    /**
     * 解析 CSV 文本为二维表（不含表头语义，调用方自己认第一行）。
     *
     * <p>行号口径是「逻辑行」：引号内的换行属于单元格内容，不产生新行；全空行直接丢弃，
     * 所以返回的行数与文件里的物理行数可能不同，调用方需自己维护「第几条数据行」。
     */
    public List<List<String>> parse(String text) {
        List<List<String>> rows = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return rows;
        }
        String body = text.startsWith(BOM) ? text.substring(BOM.length()) : text;
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (inQuotes) {
                if (c == QUOTE) {
                    if (i + 1 < body.length() && body.charAt(i + 1) == QUOTE) {
                        cell.append(QUOTE);
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    cell.append(c);
                }
                continue;
            }
            if (c == QUOTE) {
                inQuotes = true;
            } else if (c == COMMA) {
                row.add(cell.toString());
                cell.setLength(0);
            } else if (c == LF) {
                row.add(cell.toString());
                cell.setLength(0);
                commit(rows, row);
                row = new ArrayList<>();
            } else if (c != CR) {
                cell.append(c);
            }
        }
        if (cell.length() > 0 || !row.isEmpty()) {
            row.add(cell.toString());
            commit(rows, row);
        }
        return rows;
    }

    /** 生成 CSV 文本（不含 BOM，BOM 由导出接口拼）；含逗号、引号、换行的单元格自动加引号。 */
    public String build(List<List<String>> rows) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < rows.size(); i++) {
            List<String> row = rows.get(i);
            for (int j = 0; j < row.size(); j++) {
                if (j > 0) {
                    sb.append(COMMA);
                }
                sb.append(escape(row.get(j)));
            }
            sb.append(LF);
        }
        return sb.toString();
    }

    private String escape(String value) {
        if (value == null) {
            return "";
        }
        boolean needsQuote = value.indexOf(COMMA) >= 0 || value.indexOf(QUOTE) >= 0
                || value.indexOf(LF) >= 0 || value.indexOf(CR) >= 0;
        if (!needsQuote) {
            return value;
        }
        return QUOTE + value.replace("\"", "\"\"") + QUOTE;
    }

    private void commit(List<List<String>> rows, List<String> row) {
        boolean blank = row.stream().allMatch(cell -> cell == null || cell.isBlank());
        if (!blank) {
            rows.add(row);
        }
    }
}
