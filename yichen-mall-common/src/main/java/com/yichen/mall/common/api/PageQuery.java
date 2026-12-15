package com.yichen.mall.common.api;

/**
 * 分页参数归一化：页码最小 1，页大小限制在 1~100，防止一次拉全表。
 *
 * <p>Controller 的 {@code defaultValue} 只决定缺省值，用户显式传入的极大值必须在这里收口。
 */
public final class PageQuery {

    /** 单页最大条数（公开与后台接口统一）。 */
    public static final long MAX_PAGE_SIZE = 100;

    private PageQuery() {
    }

    /** 页码：小于 1 一律按第 1 页处理。 */
    public static long pageNo(long pageNo) {
        return Math.max(pageNo, 1);
    }

    /** 页大小：非正数回落到业务默认值，超过上限按上限截断。 */
    public static long pageSize(long pageSize, long defaultSize) {
        if (pageSize <= 0) {
            return defaultSize;
        }
        return Math.min(pageSize, MAX_PAGE_SIZE);
    }
}
