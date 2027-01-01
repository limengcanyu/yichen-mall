package com.yichen.mall.framework.audit;

/**
 * 审计上下文（请求内 ThreadLocal）：业务方法在算出「改前改后」之后，用这里把摘要与明细交给切面。
 *
 * <p>为什么不用 SpEL 取参数：摘要里的值几乎都是服务层算出来的（改前金额、盘亏件数、售后单号），
 * SpEL 只能读方法入参，读不到计算结果。
 *
 * <p>切面在 {@code finally} 里 {@link #clear()}，线程池复用时不会串到下一次请求。
 *
 * <p><b>聚合抑制</b>：批量动作（如批量调库存）内部会逐行调用单条动作，
 * 直接打点会变成「1 条批量 + N 条单条」的噪音。上层动作在方法体里
 * {@link #beginAggregate()} / {@link #endAggregate()} 包住循环，内层动作既不落审计行、
 * 也不污染外层摘要（{@link #summary} 等写入被忽略）。
 */
public final class AuditContext {

    private static final int SUMMARY_MAX = 255;

    private static final int DETAIL_MAX = 1000;

    private static final ThreadLocal<Holder> HOLDER = new ThreadLocal<>();

    /** 聚合深度：> 0 表示当前线程正处于「上层动作已统一留痕」的范围内。 */
    private static final ThreadLocal<Integer> AGGREGATE = new ThreadLocal<>();

    private AuditContext() {
    }

    private static Holder holder() {
        Holder holder = HOLDER.get();
        if (holder == null) {
            holder = new Holder();
            HOLDER.set(holder);
        }
        return holder;
    }

    /** 一句话摘要：谁把什么改成了什么。 */
    public static void summary(String summary) {
        if (aggregating()) {
            return;
        }
        holder().summary = truncate(summary, SUMMARY_MAX);
    }

    public static void target(Long id, String no) {
        if (aggregating()) {
            return;
        }
        Holder holder = holder();
        holder.targetId = id;
        holder.targetNo = truncate(no, 64);
    }

    /** 追加一条明细（KV 形式，敏感 key 由 {@code OperLogService} 统一打码）。 */
    public static void detail(String key, Object value) {
        if (aggregating()) {
            return;
        }
        Holder holder = holder();
        String line = key + "=" + (value == null ? "" : value);
        holder.detail = holder.detail == null ? line : holder.detail + "; " + line;
    }

    /** 进入聚合范围：内层被 {@code @AuditAction} 标注的方法不再单独留痕。 */
    public static void beginAggregate() {
        AGGREGATE.set(depth() + 1);
    }

    /** 退出聚合范围（与 {@link #beginAggregate()} 成对，异常路径也要在 finally 调用）。 */
    public static void endAggregate() {
        int next = depth() - 1;
        if (next <= 0) {
            AGGREGATE.remove();
        } else {
            AGGREGATE.set(next);
        }
    }

    static boolean aggregating() {
        return depth() > 0;
    }

    private static int depth() {
        Integer depth = AGGREGATE.get();
        return depth == null ? 0 : depth;
    }

    static Holder peek() {
        return HOLDER.get();
    }

    static void clear() {
        HOLDER.remove();
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max - 1) + "…";
    }

    /** 切面读取的快照。 */
    static final class Holder {

        private String summary;

        private String detail;

        private Long targetId;

        private String targetNo;

        String summary() {
            return summary;
        }

        String detail() {
            return truncate(detail, DETAIL_MAX);
        }

        Long targetId() {
            return targetId;
        }

        String targetNo() {
            return targetNo;
        }
    }
}
