package com.yichen.mall.tenant.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 买家侧选店选项：只暴露选店必须的字段，不含联系人、到期时间等运营信息。
 *
 * @param code     店铺编码，登录与请求头用它定位店铺
 * @param name     店铺名称
 * @param platform 是否平台自营（{@code code = plat}），前端据此置顶并标注「官方自营」
 */
@Schema(description = "买家侧店铺选项")
public record ShopOptionView(
        @Schema(description = "店铺编码", example = "plat") String code,
        @Schema(description = "店铺名称", example = "易宸商城（平台自营）") String name,
        @Schema(description = "是否平台自营", example = "true") boolean platform) {
}
