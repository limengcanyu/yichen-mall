package com.yichen.mall.framework.dto;

/**
 * 文件上传结果。
 */
public class FileUploadResult {

    /** 可公开访问的 URL */
    private String url;

    /** 原始文件名 */
    private String originalName;

    /** 文件大小（字节） */
    private long size;

    public FileUploadResult() {
    }

    public FileUploadResult(String url, String originalName, long size) {
        this.url = url;
        this.originalName = originalName;
        this.size = size;
    }

    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        this.url = url;
    }

    public String getOriginalName() {
        return originalName;
    }

    public void setOriginalName(String originalName) {
        this.originalName = originalName;
    }

    public long getSize() {
        return size;
    }

    public void setSize(long size) {
        this.size = size;
    }
}
