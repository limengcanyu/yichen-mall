package com.yichen.mall.trade.support;

import com.yichen.mall.common.exception.BizException;

/**
 * 发货入参的归一与校验（M46 从 {@code OrderService} 的私有方法提出）。
 *
 * <p>为什么提成公开纯函数：单笔发货（{@code PUT /api/admin/orders/{id}/ship}）与批量发货
 * （CSV 导入的预览与执行）必须用同一套规则。预览阶段要先算出「这行填的承运商/运单号能不能通过」，
 * 如果批量层再写一份正则，两边迟早分叉——预览说没问题、执行被单笔服务拒掉，运营会以为是系统 bug。
 *
 * <p>只做纯字符串处理，不碰数据库、不依赖 Spring 上下文，可直接单测。
 */
public final class ShipRules {

    /** 承运商名称长度上限，与 {@code ShipRequest.company} 的 {@code @Size(max = 32)} 同口径。 */
    public static final int COMPANY_MAX_LENGTH = 32;
    /** 运单号长度下限。 */
    public static final int TRACKING_NO_MIN_LENGTH = 4;
    /** 运单号长度上限，与 {@code ShipRequest.trackingNo} 的 {@code @Size(max = 64)} 同口径。 */
    public static final int TRACKING_NO_MAX_LENGTH = 64;

    private ShipRules() {
    }

    /**
     * 校验并归一承运商：trim 后 1–32 字。
     *
     * @param raw 原始入参（可为 null）
     * @return 归一后的承运商名称，非空
     * @throws BizException 为空或超长
     */
    public static String company(String raw) {
        String company = trimToNull(raw);
        if (company == null) {
            throw new BizException("请填写快递公司");
        }
        if (company.length() > COMPANY_MAX_LENGTH) {
            throw new BizException("快递公司名称过长");
        }
        return company;
    }

    /**
     * 校验并归一运单号：去内部空白、转大写、4–64 位、仅字母数字与短横线。
     *
     * @param raw 原始入参（可为 null）
     * @return 归一后的运单号（大写），非空
     * @throws BizException 为空、长度不符或含非法字符
     */
    public static String trackingNo(String raw) {
        String shipNo = trimToNull(raw);
        if (shipNo == null) {
            throw new BizException("请填写运单号");
        }
        shipNo = shipNo.replaceAll("\\s+", "").toUpperCase();
        if (shipNo.length() < TRACKING_NO_MIN_LENGTH || shipNo.length() > TRACKING_NO_MAX_LENGTH) {
            throw new BizException("运单号长度需在 " + TRACKING_NO_MIN_LENGTH + "–"
                    + TRACKING_NO_MAX_LENGTH + " 位之间");
        }
        if (!shipNo.matches("[A-Z0-9-]+")) {
            throw new BizException("运单号只能包含字母、数字与短横线");
        }
        return shipNo;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
