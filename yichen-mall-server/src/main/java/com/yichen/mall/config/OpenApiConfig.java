package com.yichen.mall.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * OpenAPI 3 文档配置：定义接口元信息与 JWT Bearer 安全方案。
 *
 * <p>访问入口：Swagger UI {@code /swagger-ui.html}、OpenAPI JSON {@code /v3/api-docs}。
 * 这些路径不在鉴权拦截器的 {@code /api/**} 范围内，可匿名访问；
 * 需要鉴权的接口在 Controller 上用 {@code @SecurityRequirement(name = OpenApiConfig.SECURITY_SCHEME)} 标注，
 * 在 Swagger UI 右上角 Authorize 输入登录返回的 token 即可调试。</p>
 */
@Configuration
public class OpenApiConfig {

    /** 安全方案名，Controller 上的 @SecurityRequirement 需引用此名称。 */
    public static final String SECURITY_SCHEME = "bearer-auth";

    @Bean
    public OpenAPI yichenMallOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("易宸商城 YiChen Mall API")
                        .description("易宸商城 · 易用的电商底座。\n\n"
                                + "接口分为管理端（/api/admin/**，ADMIN 角色）、"
                                + "会员端（/api/member/**、/api/cart、/api/orders，MEMBER/ADMIN 角色）、"
                                + "买家公开端（/api/mall/**、游客 JWT）三类。"
                                + "管理端与会员端接口需先在对应登录接口获取 token，"
                                + "再点击右上角 Authorize 填入（Bearer）。")
                        .version("v0.17.0")
                        .contact(new Contact()
                                .name("YiChen Mall")
                                .url("https://github.com/limengcanyu/yichen-mall"))
                        .license(new License()
                                .name("Apache-2.0")
                                .url("https://www.apache.org/licenses/LICENSE-2.0")))
                .components(new Components()
                        .addSecuritySchemes(SECURITY_SCHEME, new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("登录后返回的 JWT，填入时无需 Bearer 前缀")));
    }

    /** 管理端接口分组（ADMIN 令牌）。 */
    @Bean
    public GroupedOpenApi adminApi() {
        return GroupedOpenApi.builder()
                .group("admin")
                .displayName("管理端 API（ADMIN）")
                .pathsToMatch("/api/auth/**", "/api/admin/**")
                .build();
    }

    /** 会员/买家端接口分组（会员令牌、游客令牌或公开）。 */
    @Bean
    public GroupedOpenApi mallApi() {
        return GroupedOpenApi.builder()
                .group("mall")
                .displayName("买家端 API（会员/游客/公开）")
                .pathsToMatch("/api/mall/**", "/api/member/**", "/api/cart/**",
                        "/api/orders/**", "/api/payments/**", "/api/comments/**", "/api/files/upload")
                .build();
    }
}
