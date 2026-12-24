package com.yichen.mall.framework.web;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * CSV 附件下载的唯一下载出口（M52）。
 *
 * <p>此前 {@code SpuController} / {@code SkuController} / {@code AdminOrderController}
 * 各写了一份几乎逐行相同的「Content-Type + Content-Disposition + Content-Length + ResponseEntity」，
 * CSV 的 MediaType 还有 {@code parseMediaType("text/csv;charset=UTF-8")} 与
 * {@code new MediaType("text","csv",UTF_8)} 两种等价写法。统一到这里，业务模块只管攒字节。
 *
 * <p>口径：一律 {@code text/csv;charset=UTF-8} + {@code Content-Disposition: attachment}
 * （文件名由调用方给，本仓统一是 ASCII 的 {@code 前缀-yyyyMMdd-HHmm.csv}，避免各浏览器对
 * 非 ASCII 文件名的编码差异）；BOM 由调用方拼在正文头部，这里不碰内容。
 */
public final class CsvDownload {

    /** CSV 响应的 Content-Type，全项目唯一一份。 */
    public static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);

    /** 文件名时间戳：分钟级足够区分，同分钟重复导出由浏览器自动加序号。 */
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm");

    private CsvDownload() {
    }

    /** 把 CSV 字节包成附件响应（不走 {@code R<T>} 包装，浏览器直接落文件）。 */
    public static ResponseEntity<byte[]> of(byte[] body, String filename) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(CSV);
        headers.setContentDisposition(ContentDisposition.attachment().filename(filename).build());
        headers.setContentLength(body.length);
        return new ResponseEntity<>(body, headers, HttpStatus.OK);
    }

    /** 生成 {@code 前缀-yyyyMMdd-HHmm.csv}，例如 {@code orders-20261224-1530.csv}。 */
    public static String stamped(String prefix) {
        return prefix + "-" + LocalDateTime.now().format(STAMP) + ".csv";
    }
}
