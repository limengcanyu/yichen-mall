package com.yichen.mall.controller;

import com.yichen.mall.common.api.R;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 健康探活示例接口，M1 引入真实业务后可移除。
 *
 * <p>版本号取自 {@code build-info}（spring-boot-maven-plugin）生成的 {@link BuildProperties}，
 * 不再在代码里写死——否则每次发版都要改一处、漏改就一直报旧版本（v0.20.0 发布前发现仍返回 v0.18.0）。
 */
@Tag(name = "系统探活", description = "部署连通性检查：返回 pong 与当前构件版本号")
@RestController
@RequestMapping("/api")
public class PingController {

    private final ObjectProvider<BuildProperties> buildProperties;

    public PingController(ObjectProvider<BuildProperties> buildProperties) {
        this.buildProperties = buildProperties;
    }

    @Operation(summary = "探活",
            description = "免鉴权。返回 `pong @ yichen-mall v{version}`，版本号取自 build-info（BuildProperties），"
                    + "不在代码里写死；本地无构建信息时返回 dev")
    @GetMapping("/ping")
    public R<String> ping() {
        BuildProperties info = buildProperties.getIfAvailable();
        String version = info == null ? "dev" : info.getVersion();
        return R.ok("pong @ yichen-mall v" + version);
    }
}
