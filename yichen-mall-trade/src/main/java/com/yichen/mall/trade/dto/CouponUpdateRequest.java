package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 编辑优惠券模板（M22）：沿用新建请求字段，但<b>不允许改类型</b>（已领取的券面额语义不能漂移），
 * 服务端按库里原有 {@code type} 校验，请求里的 {@code type} 会被忽略。
 */
@Schema(description = "编辑优惠券模板（type 不可改，后台忽略该字段）")
public class CouponUpdateRequest extends CouponCreateRequest {
}
